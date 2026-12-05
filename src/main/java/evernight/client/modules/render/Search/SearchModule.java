package evernight.client.modules.render.Search;

import evernight.client.ClientAccess;
import evernight.client.ClientContext;
import evernight.client.audio.BuiltinSound;
import evernight.client.audio.SoundClip;
import evernight.client.modules.Module;
import evernight.client.modules.ModuleCategory;
import evernight.client.modules.client.Colors.ColorsModule;
import evernight.client.render.color.ColorUtils;
import evernight.client.render.mesh.CachedWorldMesh;
import evernight.client.render.mesh.HudTracerRenderer;
import evernight.client.render.mesh.WorldBoxRenderer;
import evernight.client.render.util.ClientRenderTypes;
import evernight.client.settings.options.ColorsSchemeChoice;
import evernight.client.utils.core.ElapsedTimer;
import evernight.client.utils.collections.NamedIdentifier;
import evernight.client.utils.combat.BoundingBoxUtils;
import evernight.client.utils.entity.EntityUtils;
import evernight.client.utils.inventory.EquipmentUtils;
import evernight.client.utils.world.ChunkScanner;
import evernight.client.utils.world.WorldUtils;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.ARGB;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.fish.AbstractFish;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.VaultBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.MapColor.Brightness;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.awt.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import evernight.client.events.core.EventHandler;
import evernight.client.events.network.MinecraftDisconnectEvent;
import evernight.client.events.network.PacketEvent;
import evernight.client.events.player.LocalPlayerTickEvent;
import evernight.client.events.render.WorldRenderEvent;
import evernight.client.events.world.ClientLevelAddEntityEvent;
import evernight.client.managers.audio.SoundManager;
import evernight.client.managers.player.RotationManager;
import evernight.client.managers.registry.BlockColorRegistry;
import evernight.client.managers.registry.ModuleRegistry;
import evernight.client.managers.registry.SocialRegistry;
import evernight.client.settings.core.NamedEntry;
import evernight.client.settings.core.Setting;
import evernight.client.settings.core.SettingLabelCondition;
import evernight.client.settings.types.BooleanSetting;
import evernight.client.settings.types.EnumSetting;
import evernight.client.settings.types.IdentifierSetting;
import evernight.client.settings.types.NumberSetting;
import evernight.client.settings.types.RegistrySetSetting;

public class SearchModule extends Module {
    private static final MutableBlockPos scanPosition;
    private static final int MAX_CACHED_BLOCKS = 100_000;
    private static ColorsModule colorsModule;

    static {
        colorsModule = ClientContext.getModule(ColorsModule.class);
        scanPosition = new MutableBlockPos();
    }

    private final Setting<Float> rangeSetting;
    private final Setting<Boolean> blocksSetting;
    private final Setting<Set<Block>> selectedBlocksSetting;
    private final Setting<HeightChoice> heightSetting;
    private final Setting<Boolean> onlyOminousSetting;
    private final Setting<Boolean> ignoreNaturalSetting;
    private final Setting<Boolean> dungeonSetting;
    private final Setting<Boolean> fortressSetting;
    private final Setting<Boolean> bastionSetting;
    private final Setting<Boolean> ancientCitySetting;
    private final Setting<Boolean> trialChambersSetting;
    private final Setting<Boolean> entitiesSetting;
    private final Setting<Set<EntityType<?>>> selectedEntitiesSetting;
    private final Setting<Boolean> ignoreVehiclesSetting;
    private final Setting<Boolean> ignoreNakedsSetting;
    private final Setting<Boolean> soundSetting;
    private final Setting<NamedIdentifier> soundTypeSetting;
    private final Setting<Float> soundVolumeSetting;
    private final Setting<Boolean> renderSetting;
    private final Setting<Integer> fillSetting;
    private final Setting<Integer> outlineSetting;
    private final Setting<Integer> tracersSetting;
    private final Map<BlockPos, SearchResult> blocksByPosition;
    private final Set<BlockPos> knownBlockPositions;
    private final ElapsedTimer soundTimer;
    private final ChunkScanner chunkScanner;
    /**
     * Bumped by every mutation of {@link #blocksByPosition}, from the render thread and from the
     * scanner thread. The block ESP mesh is rebuilt only when this no longer matches the revision
     * it was built from.
     */
    private final AtomicLong blockGeometryRevision;
    private final CachedWorldMesh blockMesh;
    private long builtGeometryRevision;
    private int builtGeometrySignature;
    private boolean alertPending;
    private int minimumBuildHeight;
    private int maximumBuildHeight;

    public SearchModule() {
        super("Search", ModuleCategory.RENDER);
        this.rangeSetting = this.add(new NumberSetting<>("Range", 512.0F, 0.0F, 512.0F).withUnit("m"));
        this.blocksSetting = this.add(new BooleanSetting("Blocks", true).markVisibilityDependency());
        this.selectedBlocksSetting = this.add(new RegistrySetSetting<>("Selected", BuiltInRegistries.BLOCK,
                new Block[]{Blocks.NETHER_PORTAL, Blocks.ENDER_CHEST, Blocks.END_PORTAL}).dependsOn(this.blocksSetting));
        this.heightSetting = this.add(new EnumSetting<>("Height", HeightChoice.NEW).dependsOn(this.blocksSetting));
        this.onlyOminousSetting = this.add(new BooleanSetting("OnlyOminous", false).dependsOn(this.blocksSetting));
        this.ignoreNaturalSetting = this.add(new BooleanSetting("IgnoreNatural", false).markVisibilityDependency().dependsOn(this.blocksSetting));
        this.dungeonSetting = this.add(new BooleanSetting("Dungeon", true).dependsOn(this.blocksSetting, this.ignoreNaturalSetting));
        this.fortressSetting = this.add(new BooleanSetting("Fortress", true).dependsOn(this.blocksSetting, this.ignoreNaturalSetting));
        this.bastionSetting = this.add(new BooleanSetting("Bastion", true).dependsOn(this.blocksSetting, this.ignoreNaturalSetting));
        this.ancientCitySetting = this.add(new BooleanSetting("AncientCity", false).dependsOn(this.blocksSetting, this.ignoreNaturalSetting));
        this.trialChambersSetting = this.add(new BooleanSetting("TrialChambers", true).dependsOn(this.blocksSetting, this.ignoreNaturalSetting));
        this.entitiesSetting = this.add(new BooleanSetting("Entities", false).markVisibilityDependency());
        this.selectedEntitiesSetting = this.add(new RegistrySetSetting<>("Selected", BuiltInRegistries.ENTITY_TYPE, new EntityType<?>[0])
                .dependsOn(this.entitiesSetting));
        this.ignoreVehiclesSetting = this.add(new BooleanSetting("IgnoreVehicles", false).dependsOn(this.entitiesSetting));
        this.ignoreNakedsSetting = this.add(new BooleanSetting("IgnoreNakeds", false).dependsOn(this.entitiesSetting));
        this.soundSetting = this.add(new BooleanSetting("Sound", false).markVisibilityDependency());
        this.soundTypeSetting = this.add(new IdentifierSetting("Type", BuiltinSound.WARNING.getIdentifier()).dependsOn(this.soundSetting));
        this.soundVolumeSetting = this.add(new NumberSetting<>("Volume", 1.0F, 0.0F, 1.0F).dependsOn(this.soundSetting));
        this.renderSetting = this.add(new BooleanSetting("Render", false).markAsGroup());
        this.fillSetting = this.add(new NumberSetting<>("Fill", 0, 0, 100).withUnit("%").dependsOn(this.renderSetting));
        this.outlineSetting = this.add(new NumberSetting<>("Outline", 100, 0, 100).withUnit("%").dependsOn(this.renderSetting));
        this.tracersSetting = this.add(new NumberSetting<>("Tracers", 50, 0, 100).withUnit("%").dependsOn(this.renderSetting));
        this.blocksByPosition = Collections.synchronizedMap(new HashMap<>());
        this.knownBlockPositions = Collections.synchronizedSet(new HashSet<>());
        this.blockGeometryRevision = new AtomicLong();
        this.blockMesh = new CachedWorldMesh();
        this.builtGeometryRevision = -1L;
        this.soundTimer = new ElapsedTimer();
        this.blocksSetting.setConfigName("SearchBlocks");
        this.entitiesSetting.setConfigName("SearchEntities");
        this.selectedBlocksSetting.setConfigName("Blocks");
        this.selectedEntitiesSetting.setConfigName("Entities");
        this.fillSetting.setBoundaryLabel("None", SettingLabelCondition.MIN);
        this.outlineSetting.setBoundaryLabel("None", SettingLabelCondition.MIN);
        this.tracersSetting.setBoundaryLabel("None", SettingLabelCondition.MIN);
        this.rangeSetting.setBoundaryLabel("Unlimited", SettingLabelCondition.MAX);
        this.onlyOminousSetting.addVisibilityPredicate(ominousIgnoredValue -> {
            return this.selectedBlocksSetting.getValue().contains(Blocks.VAULT);
        });
        this.chunkScanner = new ChunkScanner(1,
                (java.util.function.BiConsumer<ChunkPos, LevelChunk>) ((chunkPosition, chunk) -> {
                    if (this.blocksByPosition.size() > MAX_CACHED_BLOCKS) {
                        return;
                    }
                    int firstY = this.heightSetting.getValue() == HeightChoice.OLD ? 0
                            : this.minimumBuildHeight;
                    for (int localX = 0; localX < 16; localX++) {
                        int x = chunkPosition.getMinBlockX() + localX;
                        for (int y = firstY; y < this.maximumBuildHeight; y++) {
                            for (int localZ = 0; localZ < 16; localZ++) {
                                scanPosition.set(x, y, chunkPosition.getMinBlockZ() + localZ);
                                BlockState state = chunk.getBlockState(scanPosition);
                                if (this.ignoreNaturalSetting.getValue() && WorldUtils.isStructureChest(chunk,
                                        scanPosition, this.fortressSetting.getValue(), this.bastionSetting.getValue(),
                                        this.ancientCitySetting.getValue(), this.dungeonSetting.getValue(),
                                        this.trialChambersSetting.getValue())) {
                                    continue;
                                }
                                if (!this.shouldSearchBlock(state) || !this.blocksSetting.getValue()) {
                                    continue;
                                }
                                BlockPos position = scanPosition.immutable();
                                this.knownBlockPositions.add(position);
                                this.blocksByPosition.put(position, SearchResult.create(position, state));
                                this.markBlockGeometryDirty();
                                if (!this.rangeSetting.isAtMaximum()) {
                                    float range = this.rangeSetting.getValue();
                                    if (this.isOutsideRange(position, range * range)) {
                                        continue;
                                    }
                                }
                                this.alertPending = true;
                            }
                        }
                    }
                }), (java.util.function.BiConsumer<ChunkPos, LevelChunk>) ((unloadedChunkPosition, unloadedChunk) -> {
            this.blocksByPosition.keySet().removeIf(position -> isPositionInChunk(position, unloadedChunkPosition));
            this.knownBlockPositions.removeIf(position -> isPositionInChunk(position, unloadedChunkPosition));
            this.markBlockGeometryDirty();
        }),
                (java.util.function.BiConsumer<net.minecraft.core.BlockPos, net.minecraft.world.level.block.state.BlockState>) ((updatedPosition, updatedState) -> {
                    if (updatedState.isAir()) {
                        this.knownBlockPositions.remove(updatedPosition);
                    }
                    Set<?> updatedSelectedBlocks = this.selectedBlocksSetting.getValue();
                    if (updatedSelectedBlocks.contains(updatedState.getBlock())) {
                        if (updatedState.isAir()) {
                            return;
                        }
                        Map<BlockPos, SearchResult> updatedBlocks = this.blocksByPosition;
                        updatedBlocks.put(updatedPosition, SearchModule.SearchResult.create(updatedPosition, updatedState));
                        this.markBlockGeometryDirty();
                        boolean updatedNewlyKnown = this.knownBlockPositions.add(updatedPosition);
                        Setting<Float> updatedCapturedRangeBoundaryOption = this.rangeSetting;
                        if (!updatedCapturedRangeBoundaryOption.isAtMaximum()) {
                            float updatedRangeValue = (this.rangeSetting.getValue());
                            Float updatedSecondRange = this.rangeSetting.getValue();
                            float updatedSquaredRange = updatedRangeValue * updatedSecondRange;
                            if (this.isOutsideRange(updatedPosition, updatedSquaredRange)) {
                                return;
                            }
                        }
                        this.alertPending = updatedNewlyKnown;
                    } else {
                        this.blocksByPosition.remove(updatedPosition);
                        this.markBlockGeometryDirty();
                    }
                }));
        this.blocksSetting.setChangeCallback(() -> {
            if (this.blocksSetting.getValue()) {
                this.rescanBlocks();
            }
        });
        this.entitiesSetting.setChangeCallback(() -> {
            if (this.entitiesSetting.getValue()) {
                this.detectExistingEntities();
            }
        });
        this.selectedBlocksSetting.setChangeCallback(this::rescanBlocks);
        this.onlyOminousSetting.setChangeCallback(this::rescanBlocks);
        this.heightSetting.setChangeCallback(this::rescanBlocks);
    }

    private static Color getBlockColor(BlockState state) {
        BlockColorRegistry blockColors = ClientContext.blockColorRegistry;
        Block block = state.getBlock();
        Color configuredColor = blockColors.getColor(block);
        if (configuredColor != null) {
            return configuredColor;
        }
        if (state.getBlock() == Blocks.NETHER_PORTAL) {
            return new Color(128, 0, 255);
        }
        if (state.getBlock() == Blocks.ENDER_CHEST) {
            return new Color(64, 32, 96);
        }
        ClientLevel colorLevel = ClientAccess.evernightMinecraft.level;
        BlockPos colorPosition = BlockPos.ZERO;
        MapColor mapColor = state.getMapColor(colorLevel, colorPosition);
        Brightness brightness = Brightness.HIGH;
        int argb = mapColor.calculateARGBColor(brightness);
        if (state.getBlock() instanceof BedBlock bed) {
            DyeColor bedDye = bed.getColor();
            MapColor bedMapColor = bedDye.getMapColor();
            Brightness bedBrightness = Brightness.HIGH;
            argb = bedMapColor.calculateARGBColor(bedBrightness);
        }
        if (mapColor == MapColor.NONE) {
            argb = -1;
        }
        return new Color(argb, false);
    }

    private static boolean isPositionInChunk(BlockPos position, ChunkPos chunkPosition) {
        return position.getX() >= chunkPosition.getMinBlockX()
                && position.getX() <= chunkPosition.getMaxBlockX() && position.getZ() >= chunkPosition.getMinBlockZ()
                && position.getZ() <= chunkPosition.getMaxBlockZ();
    }

    private static int getMaximumBuildHeight() {
        return (int) WorldUtils.getTopY();
    }

    public static void bindModules(ModuleRegistry registry) {
        colorsModule = registry.getModule(ColorsModule.class);
    }

    private boolean shouldSearchEntity(Entity entity) {
        if (entity == ClientAccess.evernightMinecraft.player) {
            return false;
        }
        Set<?> selectedEntities = this.selectedEntitiesSetting.getValue();
        if (!selectedEntities.contains(entity.getType())) {
            return false;
        }
        Boolean ignoreVehicles = this.ignoreVehiclesSetting.getValue();
        if (ignoreVehicles && entity.isVehicle()) {
            return false;
        }
        if (entity instanceof Player player && this.ignoreNakedsSetting.getValue()) {
            boolean wearingArmor = false;
            for (ItemStack armorPiece : EquipmentUtils.getArmorStacks(player)) {
                if (!armorPiece.isEmpty()) {
                    wearingArmor = true;
                    break;
                }
            }
            if (!wearingArmor) {
                return false;
            }
        }
        if (!this.rangeSetting.isAtMaximum()) {
            float range = this.rangeSetting.getValue();
            return !this.isOutsideRange(entity.blockPosition(), range * range);
        }
        return true;
    }

    private Color getEntityColor(Entity entity) {
        Color color = Color.GRAY;
        if (entity instanceof AbstractMinecart) {
            color = Color.blue;
        }
        if (EntityUtils.isHostile(entity)) {
            color = Color.RED;
        }
        if (entity instanceof Player player) {
            SocialRegistry friends = ClientContext.socialRegistry;
            Component nameComponent = player.getName();
            String playerName = nameComponent.getString();
            Color fallbackColor = color;
            color = friends.getColor(playerName, fallbackColor);
        }
        if (entity instanceof Animal || entity instanceof AbstractFish) {
            color = Color.GREEN;
        }
        return color;
    }

    public void restartSearch() {
        this.blocksByPosition.clear();
        this.markBlockGeometryDirty();
        this.chunkScanner.stop();
        this.alertPending = false;
        this.chunkScanner.start();
        this.rescanBlocks();
    }

    private void resetChunkScanner() {
        this.chunkScanner.restartExecutor();
        this.blocksByPosition.clear();
        this.markBlockGeometryDirty();
    }

    private void rescanBlocks() {
        this.blocksByPosition.clear();
        this.markBlockGeometryDirty();
        this.scanBlocksIfWorldAvailable();
    }

    private void scanBlocksIfWorldAvailable() {
        if (!this.isWorldUnavailable()) {
            ChunkScanner scanner = this.chunkScanner;
            scanner.scanLoadedChunks();
        }
    }

    private void detectExistingEntities() {
        ClientLevel level = ClientAccess.evernightMinecraft.level;
        for (Entity entity : level.entitiesForRendering()) {
            if (this.shouldSearchEntity(entity)) {
                this.alertPending = true;
                return;
            }
        }
    }

    @Override
    public void onEnable() {
        this.alertPending = false;
        this.chunkScanner.start();
        this.rescanBlocks();
    }

    @Override
    public void onDisable() {
        this.blocksByPosition.clear();
        this.chunkScanner.stop();
        this.knownBlockPositions.clear();
        this.blockMesh.clear();
        this.builtGeometryRevision = -1L;
    }

    private void markBlockGeometryDirty() {
        this.blockGeometryRevision.incrementAndGet();
    }

    /**
     * Settings that are baked into the cached block mesh. They are compared per frame so a change in
     * one of them triggers a rebuild without every setter having to notify this module.
     */
    private int geometrySignature() {
        int signature = Integer.hashCode(this.fillSetting.getValue());
        signature = 31 * signature + Integer.hashCode(this.outlineSetting.getValue());
        return 31 * signature + Float.hashCode(this.rangeSetting.getValue());
    }

    /**
     * Rebuilds the block ESP vertex buffer when the scanned blocks, the baked settings or the anchor
     * changed. Overrides are not drawn over the buffer; it is issued as a single draw per layer.
     */
    private void updateBlockMesh(Vec3 camera) {
        // Keep the anchor close enough that the single precision vertices stay sub-pixel accurate.
        // A limited range also depends on where the player stands, so it needs a shorter leash.
        double driftLimit = this.rangeSetting.isAtMaximum() ? 256.0 : 16.0;
        boolean stale = this.blockGeometryRevision.get() != this.builtGeometryRevision
                || this.geometrySignature() != this.builtGeometrySignature
                || this.blockMesh.needsRebuild(camera, driftLimit * driftLimit);
        if (stale) {
            this.rebuildBlockMesh(camera);
        }
    }

    private void rebuildBlockMesh(Vec3 camera) {
        long revision = this.blockGeometryRevision.get();
        boolean drawFill = !this.fillSetting.isAtMinimum();
        boolean drawOutline = !this.outlineSetting.isAtMinimum();
        boolean limitRange = !this.rangeSetting.isAtMaximum();
        float range = this.rangeSetting.getValue();
        float squaredRange = range * range;
        this.blockMesh.begin(camera);
        // The render event already holds the map monitor; the scanner threads serialize on it too.
        this.blocksByPosition.forEach((position, result) -> {
            if (limitRange && this.isOutsideRange(position, squaredRange)) {
                return;
            }
            if (drawFill) {
                float alpha = this.fillSetting.getValue() * 0.01F;
                this.blockMesh.fillBox(result.bounds, ARGB.color(alpha, result.argb));
            }
            if (drawOutline) {
                float alpha = this.outlineSetting.getValue() * 0.01F;
                this.blockMesh.outlineBox(result.bounds, 1.0F, ARGB.color(alpha, result.argb));
            }
        });
        this.blockMesh.end();
        this.builtGeometryRevision = revision;
        this.builtGeometrySignature = this.geometrySignature();
    }

    private void renderBlocks(WorldRenderEvent event) {
        Vec3 camera = ClientAccess.evernightMinecraft.gameRenderer.getMainCamera().position();
        this.updateBlockMesh(camera);
        // Unclamped: the cached buffer covers everything that was scanned, and the GPU rejects what
        // is off screen without a per-block frustum test every frame.
        this.blockMesh.draw(camera, ClientRenderTypes.worldFill(), ClientRenderTypes.worldLines());
        boolean drawTracers = !this.tracersSetting.isAtMinimum();
        if (drawTracers) {
            boolean limitRange = !this.rangeSetting.isAtMaximum();
            float range = this.rangeSetting.getValue();
            float squaredRange = range * range;
            float alpha = this.tracersSetting.getValue() * 0.01F;
            this.blocksByPosition.forEach((position, result) -> {
                if (limitRange && this.isOutsideRange(position, squaredRange)) {
                    return;
                }
                HudTracerRenderer.add(result.center, ARGB.color(alpha, result.argb));
            });
        }
    }

    @EventHandler
    private void onLocalPlayerTickEvent(LocalPlayerTickEvent event) {
        this.minimumBuildHeight = ClientAccess.evernightMinecraft.level.getMinY();
        this.maximumBuildHeight = getMaximumBuildHeight();
        Boolean soundEnabled = this.soundSetting.getValue();
        if (soundEnabled && this.alertPending) {
            this.alertPending = false;
            ElapsedTimer timer = this.soundTimer;
            long soundInterval = 100L;
            if (timer.hasElapsedAndReset(soundInterval)) {
                SoundManager soundManager = ClientContext.soundManager;
                NamedIdentifier soundIdentifier = this.soundTypeSetting.getValue();
                SoundClip sound = soundManager.getSound(soundIdentifier);
                float playbackVolume = (this.soundVolumeSetting.getValue());
                sound.play(playbackVolume);
            }
        }
    }

    @EventHandler
    private void onMinecraftDisconnectEvent(MinecraftDisconnectEvent event) {
        this.resetChunkScanner();
    }

    private void renderEntities(WorldRenderEvent event) {
        ClientLevel level = ClientAccess.evernightMinecraft.level;
        for (Entity entity : level.entitiesForRendering()) {
            if (!this.shouldSearchEntity(entity)) {
                continue;
            }
            AABB bounds = BoundingBoxUtils.getRenderBounds(entity, event.getPartialTick());
            Color color = (colorsModule.schemeSetting.getValue()).transform(this.getEntityColor(entity));
            if (RotationManager.isVisible(bounds)) {
                if (!this.fillSetting.isAtMinimum()) {
                    float alpha = this.fillSetting.getValue() * 0.01F;
                    WorldBoxRenderer.fillBox(event.getPoseStack(), bounds, ColorUtils.withAlpha(color, alpha));
                }
                if (!this.outlineSetting.isAtMinimum()) {
                    float alpha = this.outlineSetting.getValue() * 0.01F;
                    Color outlineColor = ColorUtils.withAlpha(color, alpha);
                    WorldBoxRenderer.outlineBox(event.getPoseStack(), bounds, outlineColor, 1.0F);
                }
            }
            if (!this.tracersSetting.isAtMinimum()) {
                float alpha = this.tracersSetting.getValue() * 0.01F;
                Color tracerColor = ColorUtils.withAlpha(color, alpha);
                Color transformedTracerColor = (colorsModule.schemeSetting.getValue()).transform(tracerColor);
                HudTracerRenderer.add(bounds.getCenter(), transformedTracerColor);
            }
        }
    }

    @EventHandler
    private void onClientLevelAddEntityEvent(ClientLevelAddEntityEvent event) {
        Boolean soundEnabled = this.soundSetting.getValue();
        if (soundEnabled) {
            Boolean searchEntities = this.entitiesSetting.getValue();
            if (searchEntities) {
                Entity entity = event.getEntity();
                if (this.shouldSearchEntity(entity)) {
                    this.alertPending = true;
                }
            }
        }
    }

    @EventHandler
    private void onRenderWorld(WorldRenderEvent.Main event) {
        Boolean searchEntities = this.entitiesSetting.getValue();
        if (searchEntities) {
            this.renderEntities(event);
        }
        synchronized (this.blocksByPosition) {
            Boolean searchBlocks = this.blocksSetting.getValue();
            if (searchBlocks) {
                this.renderBlocks(event);
            }
        }
    }

    private boolean shouldSearchBlock(BlockState state) {
        if (state.isAir() || !this.selectedBlocksSetting.getValue().contains(state.getBlock())) {
            return false;
        }
        if (this.onlyOminousSetting.getValue() && state.is(Blocks.VAULT)) {
            return state.getValueOrElse(VaultBlock.OMINOUS, false);
        }
        return true;
    }

    private boolean isOutsideRange(BlockPos position, float squaredRange) {
        LocalPlayer player = ClientAccess.evernightMinecraft.player;
        Vec3 eyePosition = player.getEyePosition();
        double x = position.getX();
        double y = position.getY();
        double z = position.getZ();
        return eyePosition.distanceToSqr(x, y, z) > squaredRange;
    }

    @EventHandler
    private void onRespawnPacket(PacketEvent.Receive event) {
        if (event.getPacket() instanceof ClientboundRespawnPacket) {
            this.resetChunkScanner();
        }
    }

    public enum HeightChoice implements NamedEntry {
        NEW("1.18"),
        OLD("1.12");
        private final String displayName;

        HeightChoice(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String getName() {
            return this.displayName;
        }
    }

    private static class SearchResult {
        private final Vec3 center;
        private final AABB bounds;
        private final int argb;

        public SearchResult(Vec3 center, AABB bounds, int argb) {
            this.center = center;
            this.bounds = bounds;
            this.argb = argb;
        }

        static SearchModule.SearchResult create(BlockPos position, BlockState state) {
            TagKey<Block> shulkerTag = BlockTags.SHULKER_BOXES;
            VoxelShape selectedShape;
            if (state.is(shulkerTag)) {
                selectedShape = Shapes.block();
            } else {
                ClientLevel shapeLevel = ClientAccess.evernightMinecraft.level;
                selectedShape = state.getShape(shapeLevel, position);
            }
            AABB worldBounds;
            if (selectedShape.isEmpty()) {
                worldBounds = new AABB(position);
            } else {
                AABB shapeBounds = selectedShape.bounds();
                worldBounds = shapeBounds.move(position);
            }
            Color color = SearchModule.getBlockColor(state);
            Setting<ColorsSchemeChoice> schemeOption = SearchModule.colorsModule.schemeSetting;
            ColorsSchemeChoice configuredScheme = schemeOption.getValue();
            color = configuredScheme.transform(color);
            return new SearchModule.SearchResult(getBlockCenter(position), worldBounds, color.hashCode());
        }

        private static Vec3 getBlockCenter(BlockPos position) {
            return position.getCenter();
        }
    }
}
