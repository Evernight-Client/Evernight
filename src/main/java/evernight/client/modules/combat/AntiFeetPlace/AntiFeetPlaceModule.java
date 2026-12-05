package evernight.client.modules.combat.AntiFeetPlace;

import evernight.client.ClientAccess;
import evernight.client.ClientContext;
import evernight.client.events.core.EventHandler;
import evernight.client.events.player.RotationRequestEvent;
import evernight.client.managers.player.InventoryStateManager;
import evernight.client.managers.registry.ModuleRegistry;
import evernight.client.managers.player.RotationManager;
import evernight.client.managers.world.WorldStateManager;
import evernight.client.modules.Module;
import evernight.client.modules.ModuleCategory;
import evernight.client.modules.exploit.MultiTask.MultiTaskModule;
import evernight.client.modules.player.SpeedMine.SpeedMineModule;
import evernight.client.render.esp.FeatureBoxRenderer;
import evernight.client.settings.options.DimensionType;
import evernight.client.utils.core.ElapsedTimer;
import evernight.client.utils.entity.PlayerStateUtils;
import evernight.client.utils.entity.SwingAction;
import evernight.client.utils.inventory.InventoryUtils;
import evernight.client.utils.inventory.ItemUtils;
import evernight.client.utils.world.BlockInteractionUtils;
import evernight.client.utils.world.WorldUtils;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.awt.*;
import java.util.Iterator;
import java.util.Set;
import java.util.function.Predicate;
import evernight.client.modules.combat.Offhand.OffhandModule;
import evernight.client.settings.core.NamedEntry;
import evernight.client.settings.core.Setting;
import evernight.client.settings.types.BooleanSetting;
import evernight.client.settings.types.ColorSetting;
import evernight.client.settings.types.EnumSetting;
import evernight.client.settings.types.NumberSetting;

public class AntiFeetPlaceModule extends Module {
    private static SpeedMineModule speedMine = ClientContext.getModule(SpeedMineModule.class);
    private static MultiTaskModule multiTask = ClientContext.getModule(MultiTaskModule.class);
    final Setting<Boolean> renderSetting;
    private final Setting<ModeChoice> modeSetting;
    private final Setting<Integer> delaySetting;
    private final Setting<Boolean> airPlaceSetting;
    private final Setting<Boolean> raytraceSetting;
    private final Setting<Boolean> rotateSetting;
    private final Setting<Color> fillSetting;
    private final Setting<Color> outlineSetting;
    private final Setting<Float> lineWidthSetting;
    private final Setting<Boolean> fadeSetting;
    private final Setting<Float> fadeTimeSetting;
    private final ElapsedTimer placementTimer;

    public AntiFeetPlaceModule() {
        super("AntiFeetPlace", ModuleCategory.COMBAT);
        this.modeSetting = this.add(new EnumSetting<>("Mode", ModeChoice.GLASS));
        this.delaySetting = this.add(new NumberSetting<>("Delay", 0, 0, 500));
        this.airPlaceSetting = this.add(new BooleanSetting("AirPlace", false));
        this.raytraceSetting = this.add(new BooleanSetting("Raytrace", false));
        this.rotateSetting = this.add(new BooleanSetting("Rotate", true));
        this.renderSetting = this.add(new BooleanSetting("Render", false).markVisibilityDependency());
        Predicate<Object> fillVisibility = unused -> this.renderSetting.isExpanded();
        this.fillSetting = this.add(new ColorSetting("Fill", new Color(146643455, true), fillVisibility));
        Predicate<Object> outlineVisibility = unused -> this.renderSetting.isExpanded();
        this.outlineSetting = this.add(new ColorSetting("Outline", new Color(1539152383, true), outlineVisibility));
        this.lineWidthSetting = this.add(new NumberSetting<>("LineWidth", 1.0F, 0.1F, 3.0F).dependsOn(this.renderSetting));
        this.fadeSetting = this.add(new BooleanSetting("Fade", true).markVisibilityDependency().dependsOn(this.renderSetting));
        this.fadeTimeSetting = this.add(new NumberSetting<>("FadeTime", 1.0F, 0.1F, 1.0F)
                .withUnit("s").dependsOn(this.fadeSetting));
        this.placementTimer = new ElapsedTimer();
        FeatureBoxRenderer rendererSnapshot = ClientContext.featureBoxRenderer;
        FeatureBoxRenderer.RenderConfiguration renderConfiguration = new FeatureBoxRenderer.RenderConfiguration(
                this, this.fillSetting, this.outlineSetting, this.lineWidthSetting, this.fadeTimeSetting,
                () -> true, this.fadeSetting, 450);
        rendererSnapshot.register(renderConfiguration);
    }

    public static void bindModules(ModuleRegistry modules) {
        speedMine = modules.getModule(SpeedMineModule.class);
        multiTask = modules.getModule(MultiTaskModule.class);
    }

    private boolean shouldPauseReplacement() {
        SpeedMineModule positionCheckSource = speedMine;
        BlockPos miningPosition;
        if (positionCheckSource.getMiningPos() != null) {
            miningPosition = speedMine.getMiningPos();
        } else {
            miningPosition = speedMine.getRebreakPos();
        }
        if (!speedMine.isToggled() || miningPosition == null) {
            return true;
        }
        double miningProgress = speedMine.getRenderProgress();
        if (miningProgress < 0.95D && !WorldUtils.isAir(miningPosition)) {
            return true;
        }
        if (multiTask.shouldPauseModule(this)) {
            return true;
        }
        ElapsedTimer timerSnapshot = this.placementTimer;
        long delayMillis = (this.delaySetting.getValue()).intValue();
        if (!timerSnapshot.hasElapsed(delayMillis)) {
            return true;
        }
        if (!BlockInteractionUtils.canPlayerInteract() || PlayerStateUtils.isFallFlying()) {
            return true;
        }
        return OffhandModule.isRecentSwapWindowActive() || SpeedMineModule.isSwapPending();
    }

    private void replaceMinedBlock() {
        if (!this.shouldPauseReplacement()) {
            SpeedMineModule positionCheckSource = speedMine;
            BlockPos miningPosition;
            if (positionCheckSource.getMiningPos() != null) {
                miningPosition = speedMine.getMiningPos();
            } else {
                miningPosition = speedMine.getRebreakPos();
            }
            AABB placementBounds = new AABB(miningPosition);
            if (!this.hasNoEligibleEnemy(miningPosition)) {
                if (!BlockInteractionUtils.isOutsidePlacementBounds(miningPosition)) {
                    if (!BlockInteractionUtils.hasBlockingEntity(placementBounds, true, true)) {
                        BlockPos belowPositionSnapshot = miningPosition.below();
                        if (!WorldUtils.isBedrockOrObsidian(belowPositionSnapshot)) {
                            return;
                        }
                        boolean strictDirectionEnabled = BlockInteractionUtils.isStrictDirectionEnabled();
                        boolean raytraceFlag = this.raytraceSetting.getValue();
                        boolean supportStrictFlag = strictDirectionEnabled;
                        Direction supportDirection = BlockInteractionUtils.findSupportDirection(
                                miningPosition, supportStrictFlag, raytraceFlag);
                        if (supportDirection == null) {
                            if (!this.airPlaceSetting.getValue()) {
                                return;
                            }
                        }
                        int previousSlot = InventoryUtils.getSelectedSlot();
                        InventoryUtils.SwapSlot selectedItem = this.selectPlacementItem();
                        Runnable placementCallback = () -> {
                            InteractionHand interactionHand = selectedItem.hand();
                            Direction callbackDirection = supportDirection;
                            this.placeReplacement(miningPosition, callbackDirection, interactionHand);
                        };
                        InventoryUtils.runWithSwap(previousSlot, selectedItem, placementCallback);
                    }
                }
            }
        }
    }

    private void placeReplacement(BlockPos position, Direction supportDirection, InteractionHand hand) {
        this.placementTimer.reset();
        boolean airPlaceEnabled = this.airPlaceSetting.getValue();
        BlockInteractionUtils.sendPlacement(position, null, supportDirection, airPlaceEnabled, hand);
        SwingAction swingKind = SwingAction.INTERACT;
        InteractionHand swingHand = InteractionHand.MAIN_HAND;
        ClientContext.swingManager.swing(swingHand, swingKind);
        if (this.renderSetting.getValue()) {
            ClientContext.featureBoxRenderer.addBox(this, position);
        }
        if (this.rotateSetting.getValue()) {
            ClientContext.rotationManager.requestRotation(RotationManager.getRotationsToBlock(position), 350);
        }
    }

    private boolean hasNoEligibleEnemy(BlockPos position) {
        Iterator<AbstractClientPlayer> players = ClientAccess.evernightMinecraft.level.players().iterator();
        while (players.hasNext()) {
            AbstractClientPlayer target = players.next();
            if (target != ClientAccess.evernightMinecraft.player) {
                if (!ClientContext.socialRegistry.isFriendPlayer(target)) {
                    if (!target.isDeadOrDying()) {
                        if (target.isAlive()) {
                            double xSnapshot = position.getX();
                            double ySnapshot = position.getY();
                            double z = position.getZ();
                            double distanceSquared = target.distanceToSqr(xSnapshot, ySnapshot, z);
                            if (!(distanceSquared > 36.0D)) {
                                if (PlayerStateUtils.hasArmor(target)) {
                                    Set<BlockPos> candidatePositions = PlayerStateUtils.getSurroundPositions(
                                            target);
                                    if (candidatePositions.contains(position)) {
                                        boolean hasNoAdjacentAir = true;
                                        Iterator<BlockPos> feetPositions = PlayerStateUtils.getOccupiedBlockPositions(target).iterator();
                                        while (feetPositions.hasNext()) {
                                            BlockPos feetPosition = feetPositions.next();
                                            BlockState state = ClientAccess.evernightMinecraft.level.getBlockState(feetPosition);
                                            if (state.isAir()) {
                                                if (feetPosition.distManhattan(position) == 1) {
                                                    hasNoAdjacentAir = false;
                                                    break;
                                                }
                                            }
                                        }
                                        if (!hasNoAdjacentAir) {
                                            return false;
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return true;
    }

    private InventoryUtils.SwapSlot selectPlacementItem() {
        AntiFeetPlaceModule.ModeChoice mode = this.modeSetting.getValue();
        int hotbarSlot = InventoryUtils.findHotbarSlot(mode.itemPredicate);
        if (this.isHoldingPlacementItemOffhand()) {
            return new InventoryUtils.SwapSlot(InventoryUtils.getSelectedSlot(), true, InteractionHand.OFF_HAND);
        }
        if (hotbarSlot == -1) {
            if (!InventoryStateManager.wouldReachClickLimit(ClientContext.inventoryStateManager, 3)) {
                return new InventoryUtils.SwapSlot(InventoryUtils.findInventorySlot(mode.itemPredicate, true),
                        false, InteractionHand.MAIN_HAND);
            }
        }
        return new InventoryUtils.SwapSlot(hotbarSlot, true, InteractionHand.MAIN_HAND);
    }

    private boolean isHoldingPlacementItemOffhand() {
        return (this.modeSetting.getValue()).itemPredicate.test(ClientAccess.evernightMinecraft.player.getOffhandItem());
    }

    @EventHandler(priority = -100)
    public void onPlayerUpdate(RotationRequestEvent event) {
        this.replaceMinedBlock();
    }

    private enum ModeChoice implements NamedEntry {
        GLASS("Glass", (java.util.function.Predicate<net.minecraft.world.item.ItemStack>) (stack -> {
            Item itemSnapshot = stack.getItem();
            return ItemUtils.isGlass(itemSnapshot);
        })),
        ICE("Ice", (java.util.function.Predicate<net.minecraft.world.item.ItemStack>) (stack -> {
            Item packedIce = Items.PACKED_ICE;
            if (!stack.is(packedIce)) {
                WorldStateManager trackerSnapshot = ClientContext.worldStateManager;
                DimensionType dimension = trackerSnapshot.getDimension();
                if (!dimension.isNether()) {
                    Item ice = Items.ICE;
                    return stack.is(ice);
                }
                return false;
            } else {
                return true;
            }
        })),
        ANVIL("Anvil", (java.util.function.Predicate<net.minecraft.world.item.ItemStack>) (stack -> {
            Item anvil = Items.ANVIL;
            return stack.is(anvil);
        }));
        private final String displayName;
        private final Predicate<ItemStack> itemPredicate;

        ModeChoice(String displayName, Predicate<ItemStack> itemPredicate) {
            this.displayName = displayName;
            this.itemPredicate = itemPredicate;
        }

        @Override
        public String getName() {
            return this.displayName;
        }
    }
}
