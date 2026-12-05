package evernight.client.managers.player;

import com.mojang.authlib.GameProfile;
import evernight.client.ClientAccess;
import evernight.client.ClientContext;
import evernight.client.modules.misc.Fakeplayer.FakeplayerModule;
import evernight.client.modules.misc.KillEffects.KillEffectsModule;
import evernight.client.modules.player.Freecam.FreecamModule;
import evernight.client.modules.player.SpeedMine.SpeedMineModule;
import evernight.client.modules.render.LogoutSpots.LogoutSpotsModule;
import evernight.client.render.text.Translations;
import evernight.client.settings.core.Setting;
import evernight.client.utils.core.ElapsedTimer;
import evernight.client.utils.core.ServerAddressUtils;
import evernight.client.utils.chat.ChatUtils;
import evernight.client.utils.combat.DamageUtils;
import evernight.client.utils.combat.ItemAttributeUtils;
import evernight.client.utils.entity.EntityUtils;
import evernight.client.utils.inventory.EnchantmentUtils;
import evernight.client.utils.network.InteractPacketUtils;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.ClientAsset.ResourceTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.game.*;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Entity.RemovalReason;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DeathProtection;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import evernight.client.events.core.EventHandler;
import evernight.client.events.core.EventStage;
import evernight.client.events.network.MinecraftDisconnectEvent;
import evernight.client.events.network.PacketEvent;
import evernight.client.events.player.LocalPlayerSendPositionEvent;

/**
 * Owns the client-side fake player, its recorded movement frames and the related event handling.
 *
 * <p>Both the {@code /fakeplayer} command and the ClickGUI control panel drive the feature through
 * this manager, so the dummy keeps living while the user switches screens. The manager subscribes to
 * the event bus for the whole client lifetime; {@link #spawn(String)} and {@link #remove()} are the
 * only supported spawn entry points and may be called from the render thread.
 */
public final class FakeplayerManager implements ClientAccess {
    private static final Identifier PROTECTED_SKIN_TEXTURE = Identifier.fromNamespaceAndPath(
            "evernight", "textures/skin_protect.png");
    private static final String PROTECTED_SKIN_NAME = "Herobrine";
    private static final String DEFAULT_NAME = "Herobrine";
    private static final int FAKE_PLAYER_ENTITY_ID = -9344;
    private static final FreecamModule FREECAM = ClientContext.getModule(FreecamModule.class);
    private static final SpeedMineModule SPEED_MINE = ClientContext.getModule(SpeedMineModule.class);
    private static final LogoutSpotsModule LOGOUT_SPOTS = ClientContext.getModule(LogoutSpotsModule.class);
    private static final KillEffectsModule KILL_EFFECTS = ClientContext.getModule(KillEffectsModule.class);
    private static final FakeplayerModule FAKE_PLAYER_MODULE = ClientContext.getModule(FakeplayerModule.class);
    private final List<Frame> recordedFrames = new ArrayList<>();
    private final ElapsedTimer logoutSpotTimer = new ElapsedTimer();
    private SimulatedPlayer fakePlayer;
    private boolean recording;
    private boolean playing;
    private String name = DEFAULT_NAME;
    private int playbackIndex;
    private boolean logoutSpotActive;

    public FakeplayerManager() {
        ClientAccess.eventBus.subscribe(this);
    }

    /**
     * Plays the vanilla hit sound for the local attacker.
     *
     * <p>These sounds are normally broadcast by the server in {@code Player#attack}; the cancelled
     * attack packet means nothing is sent, and {@code Level#playSound} is a no-op for client-side
     * calls in this version, so the sound has to be started through {@code playLocalSound}.
     */
    private static void playAttackSound(float attackStrength, boolean critical) {
        LocalPlayer attacker = ClientAccess.evernightMinecraft.player;
        ClientLevel level = ClientAccess.evernightMinecraft.level;
        if (attacker == null || level == null) {
            return;
        }
        SoundEvent attackSound = critical ? SoundEvents.PLAYER_ATTACK_CRIT
                : attackStrength > 0.9F ? SoundEvents.PLAYER_ATTACK_STRONG
                : SoundEvents.PLAYER_ATTACK_WEAK;
        level.playLocalSound(attacker.getX(), attacker.getY(), attacker.getZ(), attackSound,
                SoundSource.PLAYERS, 1.0F, 1.0F, false);
    }

    private static boolean isCriticalAttack(LocalPlayer attacker, float attackStrength) {
        return attackStrength > 0.9F
                && attacker.fallDistance > 0.0D
                && !attacker.onGround()
                && !attacker.onClimbable()
                && !attacker.isInWater()
                && !attacker.isMobilityRestricted()
                && !attacker.isPassenger()
                && !attacker.isSprinting();
    }

    private static Vec3 recordingPosition() {
        LocalPlayer player = ClientAccess.evernightMinecraft.player;
        return player.position();
    }

    public boolean hasPlayer() {
        return this.fakePlayer != null;
    }

    public String getPlayerName() {
        return this.name;
    }

    /**
     * Whether the dummy simulates vanilla player physics (gravity, falling and block collision).
     */
    public static boolean isPhysicsEnabled() {
        return FAKE_PLAYER_MODULE == null || FAKE_PLAYER_MODULE.getPhysicsSetting().getValue();
    }

    /**
     * Whether the dummy takes part in entity collision: it can be pushed and pushes other entities.
     */
    public static boolean isCollisionEnabled() {
        return FAKE_PLAYER_MODULE == null || FAKE_PLAYER_MODULE.getCollisionSetting().getValue();
    }

    /**
     * Whether attacks and explosions can knock the dummy back.
     */
    public static boolean isKnockbackEnabled() {
        return FAKE_PLAYER_MODULE == null || FAKE_PLAYER_MODULE.getKnockbackSetting().getValue();
    }

    public boolean isRecording() {
        return this.recording;
    }

    public boolean isPlaying() {
        return this.playing;
    }

    public int getRecordedFrameCount() {
        return this.recordedFrames.size();
    }

    public boolean isLogoutSpotActive() {
        return this.logoutSpotActive;
    }

    /**
     * Spawns a new fake player with the requested name.
     *
     * <p>Returns {@code false} when there is no world to spawn into, so callers can defer the spawn
     * until the next world join. An already alive dummy is kept as is. Recording and playback are
     * always reset; the name falls back to {@code Herobrine} when blank.
     */
    public boolean spawn(String requestedName) {
        if (this.isWorldUnavailable()) {
            return false;
        }
        if (this.fakePlayer != null) {
            return true;
        }
        String playerName = requestedName == null || requestedName.isBlank()
                ? DEFAULT_NAME : requestedName.trim();
        this.resetRecordedState();
        if (this.logoutSpotActive) {
            this.toggleLogoutSpot();
        }
        this.fakePlayer = new SimulatedPlayer(ClientAccess.evernightMinecraft.player,
                ClientAccess.evernightMinecraft.level, new GameProfile(UUID.randomUUID(), playerName));
        if (FREECAM.isToggled()) {
            double cameraX = FREECAM.cameraPosition.x;
            double cameraY = FREECAM.cameraPosition.y;
            double cameraZ = FREECAM.cameraPosition.z;
            float playerYaw = ClientAccess.evernightMinecraft.player.getYRot();
            float spawnPitch = ClientAccess.evernightMinecraft.player.getXRot();
            this.fakePlayer.snapTo(cameraX, cameraY, cameraZ, playerYaw, spawnPitch);
        }
        this.fakePlayer.setId(FAKE_PLAYER_ENTITY_ID);
        ClientAccess.evernightMinecraft.level.addEntity(this.fakePlayer);
        this.fakePlayer.setOnGround(ClientAccess.evernightMinecraft.player.onGround());
        this.name = playerName;
        String spawnedMessage = Translations.format("commands.Fakeplayer.Spawned", playerName);
        ChatUtils.printChat(Component.literal(spawnedMessage), ChatUtils.createSignature(-1));
        return true;
    }

    /**
     * Removes the current fake player, if any, and resets recording and playback.
     */
    public void remove() {
        this.resetRecordedState();
        if (this.fakePlayer == null) {
            return;
        }
        if (!this.isWorldUnavailable()) {
            ClientAccess.evernightMinecraft.level.removeEntity(FAKE_PLAYER_ENTITY_ID,
                    RemovalReason.DISCARDED);
        }
        this.fakePlayer = null;
        String removedName = this.name == null ? DEFAULT_NAME : this.name;
        String removedMessage = Translations.format("commands.Fakeplayer.Removed", removedName);
        ChatUtils.printChat(Component.literal(removedMessage), ChatUtils.createSignature(-1));
    }

    private void resetRecordedState() {
        this.recordedFrames.clear();
        this.recording = false;
        this.playing = false;
    }

    /**
     * Starts or stops ticking the dummy through its totem-death animation.
     */
    public void killPlayer() {
        if (this.fakePlayer == null) {
            this.notifyPlayerMissing();
            return;
        }
        KILL_EFFECTS.trackTarget(this.fakePlayer);
        this.fakePlayer.killed = true;
    }

    /**
     * Starts recording the local player's frames, or stops and keeps the ones recorded so far.
     */
    public void toggleRecording() {
        if (!this.recording && this.isWorldUnavailable()) {
            this.notifyWorldUnavailable();
            return;
        }
        this.playing = false;
        this.recording = !this.recording;
        if (this.recording) {
            this.recordedFrames.clear();
            MutableComponent startedMessage = Component.literal(Translations.ui(
                    "commands.Fakeplayer.RecordingStarted"));
            ChatUtils.printChat(startedMessage, ChatUtils.createSignature(-1));
        } else {
            MutableComponent stoppedMessage = Component.literal(Translations.ui(
                    "commands.Fakeplayer.RecordingStopped"));
            ChatUtils.printChat(stoppedMessage, ChatUtils.createSignature(-1));
        }
    }

    /**
     * Starts or stops replaying the recorded frames on the current dummy.
     */
    public void togglePlayback() {
        if (this.fakePlayer == null) {
            this.notifyPlayerMissing();
            return;
        }
        this.playbackIndex = 0;
        this.playing = !this.playing;
        this.recording = false;
    }

    /**
     * Adds a logout spot at the dummy's position, or removes the active one.
     */
    public void toggleLogoutSpot() {
        if (!this.logoutSpotActive && this.isWorldUnavailable()) {
            this.notifyWorldUnavailable();
            return;
        }
        if (this.logoutSpotActive) {
            this.logoutSpotActive = false;
            LOGOUT_SPOTS.removeSpot("Herobrine");
            ChatUtils.printChat(Component.literal(Translations.ui(
                    "commands.Fakeplayer.LogoutSpotRemoved")), -1);
        } else {
            SimulatedPlayer player = this.fakePlayer != null ? this.fakePlayer : new SimulatedPlayer(
                    ClientAccess.evernightMinecraft.player, ClientAccess.evernightMinecraft.level,
                    new GameProfile(UUID.randomUUID(), this.name));
            String address = ServerAddressUtils.getCurrentServerAddress();
            this.logoutSpotActive = true;
            LOGOUT_SPOTS.putSpot("Herobrine", LogoutSpotsModule.LogoutSpot.capturePlayer(player, address));
            this.logoutSpotTimer.reset();
            ChatUtils.printChat(Component.literal(Translations.ui(
                    "commands.Fakeplayer.LogoutSpotAdded")), -1);
        }
        if (this.fakePlayer != null) {
            ClientAccess.evernightMinecraft.level.removeEntity(this.fakePlayer.getId(),
                    RemovalReason.DISCARDED);
            this.fakePlayer = null;
        }
    }

    private void notifyWorldUnavailable() {
        ChatUtils.printChat(Component.literal(Translations.ui(
                        "modules.Fakeplayer.NoWorld")),
                ChatUtils.createSignature(-1));
    }

    private void notifyPlayerMissing() {
        ChatUtils.printChat(Component.literal(Translations.ui(
                        "modules.Fakeplayer.NoPlayer")),
                ChatUtils.createSignature(-1));
    }

    private BlockPos getMiningIgnorePosition() {
        float miningDamage = SPEED_MINE.getMiningProgress();
        Setting<Float> damageSetting = SPEED_MINE.damageSetting;
        Float damageThreshold = damageSetting.getValue();
        float normalizedMiningDamage = miningDamage / damageThreshold;
        if (SPEED_MINE.isToggled()) {
            if (!(normalizedMiningDamage < 1.0F)) {
                return SPEED_MINE.getMiningPos();
            }
        }
        return null;
    }

    @EventHandler(priority = 100)
    private void interceptFakePlayerAttack(PacketEvent.Send event) {
        if (this.fakePlayer == null) {
            return;
        }
        if (event.getPacket() instanceof ClientboundDisconnectPacket
                || event.getPacket() instanceof ClientboundPlayerCombatKillPacket) {
            this.fakePlayer = null;
            return;
        }
        if (!(event.getPacket() instanceof ServerboundInteractPacket interactionPacket)) {
            return;
        }
        if (InteractPacketUtils.getAction(interactionPacket) != InteractPacketUtils.Action.ATTACK) {
            return;
        }
        Entity target = InteractPacketUtils.getEntity(interactionPacket);
        if (target == null || target.getId() != this.fakePlayer.getId()) {
            return;
        }
        event.cancel();
        SimulatedPlayer attackedPlayer = this.fakePlayer;
        // The packet is sent before Player#attack, which resets the charge ticker, the held weapon
        // and the sprint state afterwards. Capture the charge here and simulate synchronously so the
        // hit, knockback and particles are applied in the same tick as the click.
        LocalPlayer attacker = ClientAccess.evernightMinecraft.player;
        if (attacker == null) {
            return;
        }
        float attackStrength = attacker.getAttackStrengthScale(0.5F);
        this.simulatePlayerAttack(attackedPlayer, attackStrength);
    }

    /**
     * Applies the local player's melee hit to the dummy.
     *
     * <p>The values are the ones vanilla {@code Player#attack} uses. The weapon's attack damage is
     * rebuilt from the attribute base value and the item's own modifiers (the vanilla formula per
     * {@code ItemAttributeUtils}), so the hit scales with the held weapon, Strength and Weakness
     * instead of always using the bare-hand damage. {@link SimulatedPlayer#simulateHurt} then runs
     * the armor, resistance and absorption pipeline, and the hit spawns the same damage-indicator
     * and crit particles the server would broadcast.
     */
    private void simulatePlayerAttack(SimulatedPlayer target, float attackStrength) {
        LocalPlayer attacker = ClientAccess.evernightMinecraft.player;
        ClientLevel level = ClientAccess.evernightMinecraft.level;
        if (attacker == null || level == null || this.fakePlayer != target) {
            return;
        }
        ItemStack weapon = attacker.getWeaponItem();
        DamageSource damageSource = weapon.getDamageSource(attacker,
                () -> level.damageSources().playerAttack(attacker));
        float damage = (float) (getAttackDamage(attacker, weapon)
                * (0.2F + attackStrength * attackStrength * 0.8F));
        damage += weapon.getItem().getAttackDamageBonus(target, damage, damageSource);
        int sharpnessLevel = EnchantmentUtils.getLevel(Enchantments.SHARPNESS, weapon);
        float enchantmentDamage = sharpnessLevel > 0
                ? attackStrength * (0.5F * sharpnessLevel + 0.5F) : 0.0F;
        boolean critical = isCriticalAttack(attacker, attackStrength);
        if (critical) {
            damage *= 1.5F;
        }
        float healthBeforeHit = target.getHealth();
        if (target.simulateHurt(damageSource, damage + enchantmentDamage)) {
            spawnDamageIndicator(target, healthBeforeHit - target.getHealth());
            applyExtraKnockback(attacker, weapon, attackStrength, target);
            playAttackSound(attackStrength, critical);
            if (critical) {
                ClientAccess.evernightMinecraft.particleEngine.createTrackingEmitter(target, ParticleTypes.CRIT);
            }
            if (enchantmentDamage > 0.0F) {
                ClientAccess.evernightMinecraft.particleEngine.createTrackingEmitter(target,
                        ParticleTypes.ENCHANTED_HIT);
            }
        }
    }

    /**
     * Applies the additional attack knockback vanilla adds after the victim already took damage:
     * the attack-knockback attribute, Knockback enchantment and the sprint hit bonus.
     *
     * <p>{@code Player#attack} already applied this on the client, but the client cannot resolve
     * the Knockback enchantment (it only runs on a {@code ServerLevel}) and it ran before the base
     * hurt knockback. The attack mixin skips it for this dummy instead, and the same values are
     * replayed here in vanilla order.
     */
    private static void applyExtraKnockback(LocalPlayer attacker, ItemStack weapon, float attackStrength,
            SimulatedPlayer target) {
        if (!FakeplayerManager.isKnockbackEnabled()) {
            return;
        }
        float extraKnockback = (float) attacker.getAttributeValue(Attributes.ATTACK_KNOCKBACK);
        extraKnockback += 0.5F * EnchantmentUtils.getLevel(Enchantments.KNOCKBACK, weapon);
        if (attacker.isSprinting() && attackStrength > 0.9F) {
            extraKnockback += 0.5F;
        }
        if (extraKnockback <= 0.0F) {
            return;
        }
        float yawRadians = attacker.getYRot() * (float) (Math.PI / 180.0);
        target.knockback(extraKnockback, Mth.sin(yawRadians), -Mth.cos(yawRadians));
    }

    /**
     * Applies the explosion knockback from {@code ServerExplosion#hurtEntities}.
     *
     * <p>The server pushes every entity away from the centre with a strength based on the
     * distance, line-of-sight exposure and explosion-knockback resistance, using the eye position
     * for the direction. That is what launches players upwards in crystal PvP; a client-only dummy
     * never receives the resulting motion packet, so it is computed here from the explosion packet.
     */
    private static void applyExplosionKnockback(SimulatedPlayer target, Vec3 center, float radius) {
        if (!FakeplayerManager.isKnockbackEnabled() || radius < 1.0E-5F) {
            return;
        }
        double normalizedDistance = Math.sqrt(target.distanceToSqr(center)) / (radius * 2.0D);
        if (normalizedDistance > 1.0D) {
            return;
        }
        Vec3 direction = target.getEyePosition().subtract(center).normalize();
        float exposure = DamageUtils.getExposure(center, target, target.getBoundingBox(),
                List.of(), null, false);
        double resistance = target.getAttributeValue(Attributes.EXPLOSION_KNOCKBACK_RESISTANCE);
        double strength = (1.0D - normalizedDistance) * exposure * (1.0D - resistance);
        target.push(direction.scale(strength));
    }

    /**
     * Rebuilds the player's attack damage from the attribute base value plus the held item's
     * modifiers, the same workaround the aura cooldown uses for the attack speed attribute.
     */
    private static double getAttackDamage(LocalPlayer attacker, ItemStack weapon) {
        double damage = attacker.getAttributeBaseValue(Attributes.ATTACK_DAMAGE);
        ItemAttributeModifiers weaponModifiers = weapon.get(DataComponents.ATTRIBUTE_MODIFIERS);
        if (weaponModifiers != null) {
            damage = ItemAttributeUtils.applyModifiers(Attributes.ATTACK_DAMAGE, damage, weaponModifiers);
        }
        MobEffectInstance strength = attacker.getEffect(MobEffects.STRENGTH);
        if (strength != null) {
            damage += 3.0D * (strength.getAmplifier() + 1);
        }
        MobEffectInstance weakness = attacker.getEffect(MobEffects.WEAKNESS);
        if (weakness != null) {
            damage -= 4.0D * (weakness.getAmplifier() + 1);
        }
        return Math.max(damage, 0.0D);
    }

    /**
     * Spawns the vanilla damage-indicator hearts a server would send for a melee hit.
     */
    private static void spawnDamageIndicator(SimulatedPlayer target, float damageDealt) {
        ClientLevel level = ClientAccess.evernightMinecraft.level;
        if (level == null || damageDealt <= 2.0F) {
            return;
        }
        int count = (int) (damageDealt * 0.5F);
        double x = target.getX();
        double y = target.getY(0.5D);
        double z = target.getZ();
        for (int i = 0; i < count; i++) {
            double offsetX = level.random.nextGaussian() * 0.1D;
            double offsetZ = level.random.nextGaussian() * 0.1D;
            double velocityX = level.random.nextGaussian() * 0.2D;
            double velocityY = level.random.nextGaussian() * 0.2D;
            double velocityZ = level.random.nextGaussian() * 0.2D;
            level.addParticle(ParticleTypes.DAMAGE_INDICATOR, x + offsetX, y, z + offsetZ,
                    velocityX, velocityY, velocityZ);
        }
    }

    @EventHandler
    private void clearFakePlayerOnDisconnect(MinecraftDisconnectEvent event) {
        this.fakePlayer = null;
    }

    @EventHandler
    private void updateRecordingAndPlayback(LocalPlayerSendPositionEvent event) {
        if (this.fakePlayer != null) {
            int deathTicks = this.fakePlayer.deathTime;
            if (deathTicks > 6) {
                this.fakePlayer = null;
            }
        }
        if (this.logoutSpotActive) {
            TimeUnit expirationUnit = TimeUnit.MINUTES;
            if (this.logoutSpotTimer.hasElapsedAndReset(5L, expirationUnit)) {
                this.toggleLogoutSpot();
            }
        }
        if (event.getStage() == EventStage.Post && this.recording) {
            this.recordedFrames.add(new Frame(recordingPosition(),
                    ClientAccess.evernightMinecraft.player.getYRot(),
                    ClientAccess.evernightMinecraft.player.getXRot(),
                    ClientAccess.evernightMinecraft.player.getYHeadRot(),
                    ClientAccess.evernightMinecraft.player.getDeltaMovement(),
                    ClientAccess.evernightMinecraft.player.isShiftKeyDown(),
                    ClientAccess.evernightMinecraft.player.onGround()));
        } else if (event.getStage() == EventStage.Pre && this.fakePlayer != null && this.playing
                && !this.recordedFrames.isEmpty()) {
            this.playbackIndex = (this.playbackIndex + 1) % this.recordedFrames.size();
            Frame frame = this.recordedFrames.get(this.playbackIndex);
            float framePitch = frame.pitch();
            float frameYaw = frame.yaw();
            Vec3 framePosition = frame.position();
            this.fakePlayer.moveOrInterpolateTo(framePosition, frameYaw, framePitch);
            Vec3 frameVelocity = frame.velocity();
            this.fakePlayer.setDeltaMovement(frameVelocity);
            this.fakePlayer.setYRot(frameYaw);
            this.fakePlayer.setXRot(framePitch);
            this.fakePlayer.setYHeadRot(frame.headYaw());
            this.fakePlayer.setShiftKeyDown(frame.sneaking());
            this.fakePlayer.setOnGround(frame.onGround());
            if (this.fakePlayer.isShiftKeyDown()) {
                this.fakePlayer.setPose(Pose.CROUCHING);
            } else {
                this.fakePlayer.setPose(Pose.STANDING);
            }
        }
    }

    @EventHandler
    private void simulateExplosionDamage(PacketEvent.Receive event) {
        if (event.getPacket() instanceof ClientboundLoginPacket) {
            this.fakePlayer = null;
            return;
        }
        if (!(event.getPacket() instanceof ClientboundExplodePacket explosionPacket)) {
            return;
        }
        // Receive events are posted on the netty thread; entity state must be touched on the client
        // thread.
        ClientAccess.evernightMinecraft.execute(() -> this.simulateExplosion(explosionPacket));
    }

    private void simulateExplosion(ClientboundExplodePacket explosionPacket) {
        if (this.fakePlayer == null || ClientAccess.evernightMinecraft.level == null) {
            return;
        }
        Vec3 explosionPosition = explosionPacket.center();
        float explosionPower = explosionPacket.radius();
        double explosionDistance = Math.sqrt(this.fakePlayer.distanceToSqr(explosionPosition));
        double normalizedDistance = explosionDistance / (explosionPower * 2.0D);
        if (normalizedDistance > 1.0D) {
            return;
        }
        AABB damageBounds = this.fakePlayer.getBoundingBox();
        BlockPos miningIgnorePosition = this.getMiningIgnorePosition();
        float damage = DamageUtils.getExplosionDamage(
                explosionPosition, this.fakePlayer, damageBounds, explosionPower, true,
                miningIgnorePosition, (BlockPos) null
        );
        if (this.fakePlayer.hurtTime == 0) {
            float healthAfterDamage = EntityUtils.getHealthWithAbsorption(this.fakePlayer) - damage;
            float remainingTotalHealth = Math.max(healthAfterDamage, 0.0F);
            float maximumHealth = this.fakePlayer.getMaxHealth();
            if (remainingTotalHealth > maximumHealth) {
                this.fakePlayer.setHealth(maximumHealth);
                float remainingAbsorption = remainingTotalHealth - maximumHealth;
                this.fakePlayer.setAbsorptionAmount(remainingAbsorption);
            } else {
                this.fakePlayer.setHealth(remainingTotalHealth);
                this.fakePlayer.setAbsorptionAmount(0.0F);
            }
            DamageSource explosionDamageSource = ClientAccess.evernightMinecraft.level.damageSources()
                    .explosion(null);
            this.fakePlayer.handleDamageEvent(explosionDamageSource);
            this.fakePlayer.playHurtSoundLocally(explosionDamageSource);
        }
        applyExplosionKnockback(this.fakePlayer, explosionPosition, explosionPower);
    }

    private record Frame(Vec3 position, float yaw, float pitch, float headYaw, Vec3 velocity, boolean sneaking,
                         boolean onGround) {
    }

    public static class SimulatedPlayer extends RemotePlayer {
        private final boolean useProtectedSkin;
        private boolean killed;

        public SimulatedPlayer(Player source, ClientLevel level, GameProfile profile) {
            super(level, profile);
            this.useProtectedSkin = profile.name().equals(PROTECTED_SKIN_NAME);
            this.copyPosition(source);
            this.yRotO = this.getYRot();
            this.xRotO = this.getXRot();
            this.yHeadRot = source.yHeadRot;
            this.yHeadRotO = this.yHeadRot;
            this.yBodyRot = source.yBodyRot;
            this.yBodyRotO = this.yBodyRot;
            this.setPose(source.getPose());
            AttributeInstance maxAbsorption = this.getAttribute(Attributes.MAX_ABSORPTION);
            if (maxAbsorption != null) {
                maxAbsorption.setBaseValue(4.0D);
            }
            this.setHealth(20.0F);
            this.getInventory().replaceWith(source.getInventory());
            this.setInvulnerable(false);
            if (source.isFallFlying()) {
                this.startFallFlying();
            }
        }

        @Override
        public boolean isAlive() {
            return !this.killed;
        }

        @Override
        public void tick() {
            if (this.killed) {
                int previousDeathTime = this.deathTime++;
                if (previousDeathTime > 6) {
                    this.remove(RemovalReason.KILLED);
                }
                this.setAbsorptionAmount(0.0F);
                this.setHealth(0.0F);
                return;
            }
            ItemStack capturedOffhand = this.getOffhandItem();
            if (!capturedOffhand.is(Items.TOTEM_OF_UNDYING)) {
                Inventory capturedInventory = this.getInventory();
                ItemStack replacementTotem = new ItemStack(Items.TOTEM_OF_UNDYING, 1);
                capturedInventory.setItem(40, replacementTotem);
            }
            super.tick();
            this.tickRegenerationEffect();
        }

        /**
         * Runs the vanilla player movement for the dummy.
         *
         * <p>{@link RemotePlayer#aiStep} only interpolates network positions, so the living-entity
         * {@code travel} step is never reached for a client-only player. Calling it here gives the
         * dummy the same gravity, block collision, friction and knockback movement a real player
         * has, while interpolation and pushing stay in the super call.
         */
        @Override
        public void aiStep() {
            super.aiStep();
            if (!this.killed && FakeplayerManager.isPhysicsEnabled()) {
                this.travel(new Vec3(this.xxa, this.yya, this.zza));
            }
        }

        /**
         * Applies the Regeneration effect the vanilla totem grants.
         *
         * <p>Status effects only run their healing logic on a {@code ServerLevel}, so the client
         * dummy has to tick the effect itself. The cadence and amount match
         * {@code RegenerationMobEffect}: one health per {@code 50 >> amplifier} ticks.
         */
        private void tickRegenerationEffect() {
            MobEffectInstance regeneration = this.getEffect(MobEffects.REGENERATION);
            if (regeneration == null || this.getHealth() >= this.getMaxHealth()) {
                return;
            }
            int interval = 50 >> regeneration.getAmplifier();
            if (interval <= 0 || this.tickCount % interval == 0) {
                this.heal(1.0F);
            }
        }

        /**
         * Applies one melee hit to this client-only player.
         *
         * <p>The server normally applies damage and then sends a damage event, which is what makes
         * the client play the hurt animation and sound. A simulated player never receives that
         * packet, so the same pipeline is rebuilt here: invulnerability window, armor, protection,
         * resistance, absorption, the hurt animation and finally a locally played hurt sound.
         *
         * @return whether the hit counted, mirroring {@code LivingEntity.hurtServer}
         */
        public boolean simulateHurt(DamageSource damageSource, float damage) {
            if (this.killed || this.isDeadOrDying() || damage <= 0.0F) {
                return false;
            }
            if (this.invulnerableTime > 10) {
                float additionalDamage = damage - this.lastHurt;
                if (additionalDamage <= 0.0F) {
                    return false;
                }
                this.lastHurt = damage;
                this.applySimulatedDamage(damageSource, additionalDamage);
                return true;
            }
            this.lastHurt = damage;
            this.invulnerableTime = 20;
            this.hurtTime = this.hurtDuration = 10;
            this.applySimulatedDamage(damageSource, damage);
            this.applyHurtKnockback(damageSource);
            this.handleDamageEvent(damageSource);
            this.playHurtSoundLocally(damageSource);
            return true;
        }

        /**
         * Applies the base knockback of a damage event.
         *
         * <p>{@code LivingEntity#hurtServer} always knocks the victim back by 0.4 when a hit lands
         * and the damage type allows it. A client-only dummy never runs that method, so only the
         * extra knockback from {@code Player#attack} (Knockback enchantment or a sprint hit) would
         * reach it, leaving ordinary hits without any knockback.
         */
        private void applyHurtKnockback(DamageSource damageSource) {
            if (!FakeplayerManager.isKnockbackEnabled()
                    || damageSource.is(DamageTypeTags.NO_KNOCKBACK)) {
                return;
            }
            Vec3 sourcePosition = damageSource.getSourcePosition();
            if (sourcePosition == null) {
                return;
            }
            this.knockback(0.4F, sourcePosition.x() - this.getX(), sourcePosition.z() - this.getZ());
        }

        /**
         * Plays the hurt sound for the local client.
         *
         * <p>{@code LivingEntity#handleDamageEvent} calls {@code Entity#playSound}, which passes
         * {@code null} to {@code Level#playSound}; {@code ClientLevel} drops such calls, so a
         * client-only entity has to start the sound through {@code playLocalSound} instead.
         */
        private void playHurtSoundLocally(DamageSource damageSource) {
            SoundEvent hurtSound = this.getHurtSound(damageSource);
            ClientLevel level = ClientAccess.evernightMinecraft.level;
            if (hurtSound == null || level == null) {
                return;
            }
            float firstJitter = this.random.nextFloat();
            float secondJitter = this.random.nextFloat();
            float pitch = (firstJitter - secondJitter) * 0.2F + 1.0F;
            level.playLocalSound(this, hurtSound, SoundSource.PLAYERS, this.getSoundVolume(), pitch);
        }

        private void applySimulatedDamage(DamageSource damageSource, float damage) {
            float damageAfterArmor = this.getDamageAfterArmorAbsorb(damageSource, damage);
            float damageAfterEffects = this.getDamageAfterMagicAbsorb(damageSource, damageAfterArmor);
            if (!damageSource.is(DamageTypeTags.BYPASSES_EFFECTS)
                    && !damageSource.is(DamageTypeTags.BYPASSES_ENCHANTMENTS)) {
                int protection = this.getProtectionLevel();
                if (protection > 0) {
                    damageAfterEffects = CombatRules.getDamageAfterMagicAbsorb(damageAfterEffects, protection);
                }
            }
            float absorption = this.getAbsorptionAmount();
            float healthDamage = Math.max(damageAfterEffects - absorption, 0.0F);
            this.setAbsorptionAmount(absorption - (damageAfterEffects - healthDamage));
            if (healthDamage <= 0.0F) {
                return;
            }
            this.setHealth(this.getHealth() - healthDamage);
        }

        /**
         * Sums the vanilla Protection levels of the worn armor.
         *
         * <p>{@code LivingEntity#getDamageAfterMagicAbsorb} can only read protection enchantments
         * through a {@code ServerLevel}, so the client-side simulation has to add them back.
         */
        private int getProtectionLevel() {
            int protection = 0;
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                if (slot.getType() == EquipmentSlot.Type.HUMANOID_ARMOR) {
                    protection += EnchantmentUtils.getLevel(Enchantments.PROTECTION, slot, this);
                }
            }
            return Math.min(protection, 20);
        }

        @Override
        public boolean isPushable() {
            return FakeplayerManager.isCollisionEnabled() && super.isPushable();
        }

        @Override
        public boolean isAttackable() {
            return true;
        }

        @Override
        public boolean ignoreExplosion(Explosion ignoredExplosion) {
            return false;
        }

        @Override
        public boolean fireImmune() {
            return true;
        }

        @Override
        public void setHealth(float health) {
            super.setHealth(health);
            if (this.getHealth() > 0.0F || this.killed) {
                return;
            }
            // Mirror the vanilla totem: one health plus the DeathProtection component effects.
            super.setHealth(1.0F);
            this.applyTotemProtection();
        }

        private void applyTotemProtection() {
            ItemStack totem = new ItemStack(Items.TOTEM_OF_UNDYING);
            DeathProtection deathProtection = totem.get(DataComponents.DEATH_PROTECTION);
            if (deathProtection != null) {
                deathProtection.applyEffects(totem, this);
            }
            ClientLevel level = ClientAccess.evernightMinecraft.level;
            if (level == null) {
                return;
            }
            ClientAccess.evernightMinecraft.particleEngine.createTrackingEmitter(this,
                    ParticleTypes.TOTEM_OF_UNDYING, 30);
            level.playLocalSound(this.getX(), this.getY(), this.getZ(), SoundEvents.TOTEM_USE,
                    this.getSoundSource(), 1.0F, 1.0F, false);
            ClientAccess.eventBus.post(new PacketEvent.Receive(
                    new ClientboundEntityEventPacket(this, (byte) 35)));
        }

        @Override
        protected void tickDeath() {
            this.deathTime = 0;
        }

        @Override
        protected void doPush(Entity entity) {
            if (FakeplayerManager.isCollisionEnabled()) {
                super.doPush(entity);
            }
        }

        @Override
        public PlayerSkin getSkin() {
            if (this.useProtectedSkin) {
                PlayerSkin originalSkin = super.getSkin();
                ResourceTexture protectedTexture = new ResourceTexture(PROTECTED_SKIN_TEXTURE,
                        PROTECTED_SKIN_TEXTURE);
                return new PlayerSkin(protectedTexture, originalSkin.cape(), originalSkin.elytra(),
                        PlayerModelType.WIDE, originalSkin.secure());
            }
            return super.getSkin();
        }
    }
}
