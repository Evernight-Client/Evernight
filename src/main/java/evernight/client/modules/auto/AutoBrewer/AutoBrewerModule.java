package evernight.client.modules.auto.AutoBrewer;

import evernight.client.events.core.EventHandler;
import evernight.client.events.player.LocalPlayerTickEvent;
import evernight.client.managers.player.RotationManager;
import evernight.client.modules.Keybind;
import evernight.client.modules.Module;
import evernight.client.modules.ModuleCategory;
import evernight.client.render.text.Translations;
import evernight.client.settings.core.NamedEntry;
import evernight.client.settings.core.Setting;
import evernight.client.settings.types.BooleanSetting;
import evernight.client.settings.types.EnumSetting;
import evernight.client.settings.types.NumberSetting;
import evernight.client.utils.chat.ChatUtils;
import evernight.client.utils.inventory.ContainerInteractionUtils;
import evernight.client.utils.inventory.InventoryUtils;
import evernight.client.utils.network.PacketSender;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.BrewingStandMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Brewing butler: manages every brewing stand within arm's reach and brews turtle master or strength
 * potions on all of them in parallel.
 *
 * <p>Each stand within {@link #REACH} blocks is opened in turn, loaded and then left alone while it
 * bubbles. Stands keep their own timer derived from the brewing menu countdown and the measured tick
 * duration, so the module comes back exactly when a step finished. It never path finds or walks: only
 * blocks and frames within reach are touched, and anything out of reach is reported instead.
 *
 * <p>Containers are located through item frame markers. The item shown in a frame declares what is in
 * its nearest barrel or shulker box: nether wart, blaze powder, glowstone dust, redstone, turtle helmet
 * or gunpowder for materials, a water bottle for the water barrel, and rotten flesh for the junk chest
 * used by the one-shot cleanup mode. The finished potions go to the nearest chest or shulker box.
 *
 * <p>This is a port of the FO addon's brewing module. Only one family and one variant are brewed at a
 * time, but every stand found is used. Fuel is not handled: blaze powder has to be supplied into the
 * brewing stand by a hopper, and the module only waits for it.
 */
public class AutoBrewerModule extends Module {
    private static final int INGREDIENT_SLOT = 3;
    private static final int SCAN_INTERVAL_TICKS = 200;
    private static final int GUI_TIMEOUT_TICKS = 40;
    private static final int MAX_OPEN_RETRIES = 3;
    private static final int STATE_TIMEOUT_TICKS = 20 * 20;
    private static final int REACH_TIMEOUT_TICKS = 20 * 15;
    private static final int FUEL_WARN_TICKS = 20 * 5;
    private static final int FUEL_TIMEOUT_TICKS = 20 * 15;
    private static final int BREW_START_TIMEOUT_TICKS = 20 * 10;
    private static final int INVENTORY_SIZE = 36;
    private static final int OUTPUT_BATCH_SIZE = 6;

    /** Fixed arm length in blocks. */
    private static final double REACH = 4.5;
    /** Item frames are only markers, so they may be found a little farther than the arm length. */
    private static final double MARKER_RANGE = REACH + 4.0;
    /** One cleanup batch: after this many stands the collected junk is dumped into the junk chest. */
    private static final int CLEANUP_BATCH = 4;

    /** How many potions the module brews before the run finishes. */
    public enum RunMode implements NamedEntry {
        ONCE("Once"),
        FOREVER("Forever");

        private final String name;

        RunMode(String name) {
            this.name = name;
        }

        @Override
        public String getName() {
            return this.name;
        }
    }

    private enum State {
        WAIT_SCAN,
        CLEAN_WAIT,
        CLEAN_GO,
        CLEAN_OPEN,
        CLEAN_STEP,
        JUNK_GO,
        JUNK_OPEN,
        JUNK_STEP,
        SCAN,
        SUPPLY_GO,
        SUPPLY_OPEN,
        SUPPLY_TAKE,
        STAND_GO,
        STAND_OPEN,
        STAND_STEP,
        DEPOSIT_GO,
        DEPOSIT_OPEN,
        DEPOSIT_STEP,
        WAIT,
        DONE,
        FAILED
    }

    private enum VisitKind {
        START,
        ADVANCE
    }

    /** Result of one world scan: the marked containers and the output container. */
    private record Site(BlockPos waterBarrel, Map<Item, BlockPos> materialContainers, BlockPos output) {
    }

    /** Task and timing of a single brewing stand. */
    private static final class StandJob {
        private final BlockPos pos;
        private int phase;
        private boolean brewing;
        private boolean pendingNext;
        private boolean skipped;
        private boolean done;
        private long dueMs;
        private long lastCheckMs;
        private int lastBrewTime = -1;
        private int fuelWaitTicks;
        private boolean fuelWarned;

        private StandJob(BlockPos pos) {
            this.pos = pos;
        }
    }

    private final Setting<BrewPotionChain.Family> targetSetting;
    private final Setting<BrewPotionChain.Variant> variantSetting;
    private final Setting<Boolean> splashSetting;
    private final Setting<Boolean> cleanupSetting;
    private final Setting<Integer> supplyMultiplierSetting;
    private final Setting<RunMode> runModeSetting;
    private final Setting<Boolean> autoDisableSetting;

    private State state = State.SCAN;
    private State lastState = State.SCAN;
    private int stateTicks;
    private boolean pendingStart = true;

    private Site site;
    private final List<StandJob> jobs = new ArrayList<>();

    private int scanCooldown;
    private int closeWait;
    private int waitTicks;
    private int openRetries;
    private int reachWarnTicks;

    private StandJob currentJob;
    private VisitKind visitKind;
    private BlockPos visitPos;

    private BlockPos supplyPos;
    private Item supplyItem;
    private int supplyNeed;

    private double tickMsEma = 50.0;
    private State afterSupplyState = State.SCAN;
    private int supplyPendingTarget;
    private int supplyPendingTicks;
    private String lastMissingNotice = "";

    private boolean cleanupActive;
    private final List<BlockPos> cleanupStands = new ArrayList<>();
    private int cleanupIndex;
    private int cleanupStandsSinceDump;
    private final List<ItemStack> junkSamples = new ArrayList<>();
    private BlockPos junkChest;
    private final Set<Item> exhaustedItems = new HashSet<>();
    private boolean exhaustedWater;

    public AutoBrewerModule() {
        super("AutoBrewer", ModuleCategory.AUTO);
        this.targetSetting = this.add(new EnumSetting<>("BrewTarget", BrewPotionChain.Family.TURTLE_MASTER));
        this.variantSetting = this.add(new EnumSetting<>("BrewVariant", BrewPotionChain.Variant.BASE));
        this.splashSetting = this.add(new BooleanSetting("BrewSplash", false));
        this.cleanupSetting = this.add(new BooleanSetting("BrewCleanup", false));
        this.supplyMultiplierSetting = this.add(new NumberSetting<>("BrewSupplyMultiplier", 1, 1, 8));
        this.runModeSetting = this.add(new EnumSetting<>("BrewRunMode", RunMode.ONCE));
        BooleanSetting autoDisable = new BooleanSetting("BrewAutoDisable", true);
        autoDisable.addVisibilityPredicate(ignored -> this.runModeSetting.getValue() == RunMode.ONCE);
        this.autoDisableSetting = this.add(autoDisable);
        // Escape is the quick emergency stop requested for this module; it can be rebound like any
        // other module binding.
        this.setKeybind(Keybind.toggle(GLFW.GLFW_KEY_ESCAPE, false));
    }

    @Override
    public void onEnable() {
        this.state = State.SCAN;
        this.lastState = State.SCAN;
        this.stateTicks = 0;
        this.pendingStart = true;
        this.site = null;
        this.jobs.clear();
        this.currentJob = null;
        this.visitKind = null;
        this.visitPos = null;
        this.supplyPos = null;
        this.supplyItem = null;
        this.supplyNeed = 0;
        this.scanCooldown = 0;
        this.closeWait = 0;
        this.waitTicks = 0;
        this.openRetries = 0;
        this.reachWarnTicks = 0;
        this.tickMsEma = 50.0;
        this.exhaustedItems.clear();
        this.exhaustedWater = false;
        this.afterSupplyState = State.SCAN;
        this.supplyPendingTarget = 0;
        this.supplyPendingTicks = 0;
        this.lastMissingNotice = "";
        this.cleanupActive = false;
        this.cleanupStands.clear();
        this.cleanupIndex = 0;
        this.cleanupStandsSinceDump = 0;
        this.junkSamples.clear();
        this.junkChest = null;
    }

    // ---------------------------------------------------------------- main loop

    @EventHandler
    private void onTick(LocalPlayerTickEvent event) {
        if (evernightMinecraft.player == null || evernightMinecraft.level == null) {
            return;
        }
        if (evernightMinecraft.player.isDeadOrDying()) {
            this.fail();
            return;
        }
        if (this.scanCooldown > 0) {
            this.scanCooldown--;
        }
        if (this.pendingStart) {
            this.startRun();
        }
        // The one-shot cleanup switch runs once and turns itself off afterwards.
        if (this.cleanupSetting.getValue()) {
            if (!this.cleanupActive) {
                this.startCleanup();
            }
        } else if (this.cleanupActive) {
            this.abortCleanup();
        }
        if (this.closeWait > 0) {
            this.closeWait--;
            return;
        }
        if (this.isContainerOpen() && !this.stateExpectsGui()) {
            this.closeScreen();
            return;
        }
        if (this.state != this.lastState) {
            this.lastState = this.state;
            this.stateTicks = 0;
        } else if (this.state != State.WAIT && this.state != State.SCAN && this.state != State.CLEAN_WAIT
                && this.state != State.DONE && this.state != State.FAILED) {
            if (++this.stateTicks > STATE_TIMEOUT_TICKS) {
                this.fail();
                return;
            }
        }
        if (this.scanCooldown <= 0) {
            this.scan();
            this.scanCooldown = this.state == State.WAIT_SCAN ? 20 : SCAN_INTERVAL_TICKS;
        }
        if (this.cleanupActive) {
            this.tickCleanup();
            return;
        }
        switch (this.state) {
            case WAIT_SCAN -> this.tickWaitScan();
            case SCAN, WAIT -> this.plan();
            case SUPPLY_GO -> this.tickSupplyGo();
            case SUPPLY_OPEN -> this.tickSupplyOpen();
            case SUPPLY_TAKE -> this.tickSupplyTake();
            case STAND_GO -> this.tickStandGo();
            case STAND_OPEN -> this.tickStandOpen();
            case STAND_STEP -> this.tickStandStep();
            case DEPOSIT_GO -> this.tickDepositGo();
            case DEPOSIT_OPEN -> this.tickDepositOpen();
            case DEPOSIT_STEP -> this.tickDepositStep();
            case DONE, FAILED -> {
            }
        }
    }

    private void startRun() {
        this.pendingStart = false;
        this.state = State.WAIT_SCAN;
        this.scanCooldown = 0;
        this.waitTicks = 0;
        this.jobs.clear();
    }

    /** Waits until the stands and every marked container of the current batch have been found. */
    private void tickWaitScan() {
        if (this.site == null) {
            if (this.scanCooldown <= 0) {
                this.scan();
            }
            return;
        }
        List<String> missing = this.missingForStart();
        if (missing.isEmpty()) {
            this.lastMissingNotice = "";
            this.state = State.SCAN;
            return;
        }
        String notice = String.join(Translations.ui("modules.AutoBrewer.ListSeparator"), missing);
        if (!notice.equals(this.lastMissingNotice)) {
            this.lastMissingNotice = notice;
            this.chat(Translations.format("modules.AutoBrewer.MissingSetup", notice));
        }
    }

    /** @return the positions and materials the run still needs, empty when everything was found */
    private List<String> missingForStart() {
        List<String> missing = new ArrayList<>();
        if (this.jobs.isEmpty()) {
            missing.add(Translations.ui("modules.AutoBrewer.MissingBrewingStand"));
        }
        if (this.site == null) {
            missing.add(Translations.ui("modules.AutoBrewer.MissingScanResult"));
            return missing;
        }
        if (this.site.waterBarrel() == null) {
            missing.add(Translations.ui("modules.AutoBrewer.MissingWaterBarrel"));
        }
        BrewPotionChain.Batch batch = this.batch();
        if (!this.site.materialContainers().containsKey(Items.NETHER_WART)) {
            missing.add(Translations.format("modules.AutoBrewer.MissingMaterialContainer", displayName(Items.NETHER_WART)));
        }
        Item base = BrewPotionChain.baseIngredient(batch.family());
        if (!this.site.materialContainers().containsKey(base)) {
            missing.add(Translations.format("modules.AutoBrewer.MissingMaterialContainer", displayName(base)));
        }
        Item variant = BrewPotionChain.variantIngredient(batch.variant());
        if (variant != null && !this.site.materialContainers().containsKey(variant)) {
            missing.add(Translations.format("modules.AutoBrewer.MissingMaterialContainer", displayName(variant)));
        }
        if (this.splash() && !this.site.materialContainers().containsKey(Items.GUNPOWDER)) {
            missing.add(Translations.format("modules.AutoBrewer.MissingMaterialContainer", displayName(Items.GUNPOWDER)));
        }
        return missing;
    }

    private BrewPotionChain.Batch batch() {
        return new BrewPotionChain.Batch(this.targetSetting.getValue(), this.variantSetting.getValue());
    }

    private boolean splash() {
        return this.splashSetting.getValue();
    }

    /** @return all ingredients of the current batch in brewing order */
    private List<Item> brewSteps() {
        return BrewPotionChain.steps(this.batch(), this.splash());
    }

    /** @return the ingredient of the given step, or {@code null} when the step is out of range */
    private Item stepIngredient(int step) {
        List<Item> steps = this.brewSteps();
        return step >= 0 && step < steps.size() ? steps.get(step) : null;
    }

    private void resetJob(StandJob job) {
        job.phase = 0;
        job.brewing = false;
        job.pendingNext = false;
        job.skipped = false;
        job.done = false;
        job.dueMs = 0;
        job.lastCheckMs = 0;
        job.lastBrewTime = -1;
        job.fuelWaitTicks = 0;
        job.fuelWarned = false;
    }

    private void finishRun() {
        this.state = State.DONE;
        if (this.runModeSetting.getValue() == RunMode.ONCE && this.autoDisableSetting.getValue()) {
            this.toggle();
        }
    }

    /** Stops the module silently; only material and fuel problems are reported in chat. */
    private void fail() {
        this.state = State.FAILED;
        this.toggle();
    }

    // ---------------------------------------------------------------- scheduling

    private void plan() {
        if (this.jobs.isEmpty()) {
            this.fail();
            return;
        }
        int potions = this.countPlayer(stack -> this.isProducedPotion(stack));
        boolean allDone = this.jobs.stream().allMatch(job -> job.done);
        boolean hasOutput = this.site != null && this.site.output() != null;
        if (potions > 0 && hasOutput && (potions >= OUTPUT_BATCH_SIZE || allDone)) {
            this.beginDeposit();
            return;
        }
        if (allDone) {
            if (potions > 0 && hasOutput) {
                this.beginDeposit();
            } else if (potions > 0) {
                this.finishRun();
            } else if (this.runModeSetting.getValue() == RunMode.FOREVER) {
                this.state = State.WAIT;
            } else {
                this.finishRun();
            }
            return;
        }
        long now = System.currentTimeMillis();
        for (StandJob job : this.jobs) {
            if (job.done || job.brewing) {
                continue;
            }
            this.beginStand(job, VisitKind.START);
            return;
        }
        StandJob earliest = null;
        for (StandJob job : this.jobs) {
            if (job.done || !job.brewing) {
                continue;
            }
            if (job.dueMs <= now) {
                this.beginStand(job, VisitKind.ADVANCE);
                return;
            }
            if (earliest == null || job.dueMs < earliest.dueMs) {
                earliest = job;
            }
        }
        if (earliest != null) {
            this.state = State.WAIT;
            return;
        }
        this.finishRun();
    }

    private void beginStand(StandJob job, VisitKind kind) {
        this.currentJob = job;
        this.visitKind = kind;
        this.visitPos = job.pos;
        this.state = State.STAND_GO;
        this.openRetries = 0;
        this.waitTicks = 0;
        this.reachWarnTicks = 0;
    }

    private void beginSupply(BlockPos container, Item item, int need, State after) {
        this.afterSupplyState = after;
        this.supplyPos = container;
        this.supplyItem = item;
        this.supplyNeed = need;
        this.state = State.SUPPLY_GO;
        this.openRetries = 0;
        this.waitTicks = 0;
        this.reachWarnTicks = 0;
    }

    private void beginDeposit() {
        this.state = State.DEPOSIT_GO;
        this.openRetries = 0;
        this.waitTicks = 0;
        this.reachWarnTicks = 0;
    }

    // ---------------------------------------------------------------- supply

    /** @return how many more items of that type the unfinished stands still need */
    private int pendingCount(Item item) {
        List<Item> steps = this.brewSteps();
        int index = steps.indexOf(item);
        if (index < 0) {
            return 0;
        }
        int count = 0;
        for (StandJob job : this.jobs) {
            if (job.done) {
                continue;
            }
            boolean started = job.phase > 0 || job.brewing || job.pendingNext;
            int next;
            if (!started) {
                next = 0;
            } else if (job.pendingNext) {
                next = job.phase;
            } else {
                next = job.phase + 1;
            }
            if (index >= next) {
                count++;
            }
        }
        return count;
    }

    /**
     * How much to fetch in one trip: variant ingredients and gunpowder are topped up to a full stack,
     * stackable materials follow the remaining demand, and non stackable ones (water bottles, turtle
     * helmets) are fetched in multiples of two stands.
     */
    private int amountToFetch(Item item) {
        BrewPotionChain.Batch batch = this.batch();
        int per = Math.max(1, BrewPotionChain.requirements(batch, this.splash()).getOrDefault(item, 1));
        int pending = Math.max(per, this.pendingCount(item));
        int maxStack = Math.max(1, new ItemStack(item).getMaxStackSize());
        if (item == BrewPotionChain.variantIngredient(batch.variant()) || item == Items.GUNPOWDER) {
            return maxStack;
        }
        if (maxStack > 1) {
            return Math.max(per, Math.min(pending, maxStack));
        }
        return Math.max(per, per * 2 * this.supplyMultiplierSetting.getValue());
    }

    /**
     * Fetches a missing material (or water bottles when {@code item} is {@code null}) from its marked
     * container and returns to the stand afterwards.
     *
     * @return whether the module continues with a supply trip
     */
    private boolean fetchMissing(Item item) {
        if (item == null) {
            if (this.exhaustedWater) {
                this.notifyMissingMaterial(waterBottleName(),
                        Translations.ui("modules.AutoBrewer.MissingReasonExhausted"));
                this.fail();
                return false;
            }
            BlockPos barrel = this.site == null ? null : this.site.waterBarrel();
            if (barrel == null) {
                this.notifyMissingMaterial(waterBottleName(),
                        Translations.ui("modules.AutoBrewer.MissingReasonNoContainer"));
                this.fail();
                return false;
            }
            this.closeScreen();
            this.beginSupply(barrel, null,
                    BrewPotionChain.BOTTLES_PER_BATCH * 2 * this.supplyMultiplierSetting.getValue(), State.STAND_GO);
            return true;
        }
        if (this.exhaustedItems.contains(item)) {
            this.notifyMissingMaterial(displayName(item),
                    Translations.ui("modules.AutoBrewer.MissingReasonExhausted"));
            this.fail();
            return false;
        }
        BlockPos container = this.site == null ? null : this.site.materialContainers().get(item);
        if (container == null) {
            this.notifyMissingMaterial(displayName(item),
                    Translations.ui("modules.AutoBrewer.MissingReasonNoContainer"));
            this.fail();
            return false;
        }
        this.closeScreen();
        this.beginSupply(container, item, this.amountToFetch(item), State.STAND_GO);
        return true;
    }

    private void tickSupplyGo() {
        if (this.supplyPos == null) {
            this.state = State.SCAN;
            return;
        }
        if (!this.reachable(this.supplyPos)) {
            this.warnReach();
            return;
        }
        this.openBlock(this.supplyPos);
        this.state = State.SUPPLY_OPEN;
        this.waitTicks = 0;
        this.openRetries = 0;
    }

    private void tickSupplyOpen() {
        if (this.isStorageOpen()) {
            this.state = State.SUPPLY_TAKE;
            return;
        }
        if (++this.waitTicks > GUI_TIMEOUT_TICKS) {
            if (++this.openRetries > MAX_OPEN_RETRIES || this.supplyPos == null) {
                this.fail();
                return;
            }
            this.openBlock(this.supplyPos);
            this.waitTicks = 0;
        }
    }

    private void tickSupplyTake() {
        if (!this.isStorageOpen()) {
            this.state = State.SCAN;
            return;
        }
        int actual = this.countTarget(this.supplyItem);
        // A click from the previous tick has not been confirmed yet: wait for the slot update so the
        // same slot is not moved twice.
        if (this.supplyPendingTarget > 0) {
            if (actual >= this.supplyPendingTarget || actual >= this.supplyNeed) {
                this.supplyPendingTarget = 0;
                this.supplyPendingTicks = 0;
            } else if (++this.supplyPendingTicks > GUI_TIMEOUT_TICKS) {
                this.supplyPendingTarget = 0;
                this.supplyPendingTicks = 0;
            } else {
                return;
            }
        }
        if (actual >= this.supplyNeed) {
            this.closeScreen();
            this.state = this.afterSupplyState;
            this.afterSupplyState = State.SCAN;
            return;
        }
        if (this.freeSlots() <= 0) {
            this.closeScreen();
            this.fail();
            return;
        }
        AbstractContainerMenu menu = this.handler();
        if (menu == null) {
            return;
        }
        int containerSize = menu.slots.size() - INVENTORY_SIZE;
        List<Integer> candidates = new ArrayList<>();
        for (int slot = 0; slot < containerSize; slot++) {
            ItemStack stack = menu.getSlot(slot).getItem();
            if (this.supplyItem == null ? BrewPotionChain.isWaterBottle(stack) : stack.is(this.supplyItem)) {
                candidates.add(slot);
            }
        }
        if (candidates.isEmpty()) {
            this.closeScreen();
            if (actual <= 0) {
                String missingName = this.supplyItem == null ? waterBottleName() : displayName(this.supplyItem);
                this.notifyMissingMaterial(missingName,
                        Translations.ui("modules.AutoBrewer.MissingReasonContainerEmpty"));
                this.fail();
                return;
            }
            // Part of the request was already taken: keep that and retry after the next scan.
            if (this.supplyItem == null) {
                this.exhaustedWater = true;
            } else {
                this.exhaustedItems.add(this.supplyItem);
            }
            this.state = this.afterSupplyState;
            this.afterSupplyState = State.SCAN;
            return;
        }
        int deficit = this.supplyNeed - actual;
        int clicks = 0;
        int gain = 0;
        for (int slot : candidates) {
            if (deficit <= 0) {
                break;
            }
            int count = Math.max(1, menu.getSlot(slot).getItem().getCount());
            this.quickMove(slot);
            deficit -= count;
            gain += count;
            clicks++;
        }
        if (clicks > 0) {
            this.supplyPendingTarget = actual + gain;
            this.supplyPendingTicks = 0;
        }
    }

    // ---------------------------------------------------------------- brewing stand

    private void tickStandGo() {
        if (this.visitPos == null) {
            this.state = State.SCAN;
            return;
        }
        if (!this.reachable(this.visitPos)) {
            this.warnReach();
            return;
        }
        this.openBlock(this.visitPos);
        this.state = State.STAND_OPEN;
        this.waitTicks = 0;
        this.openRetries = 0;
    }

    private void tickStandOpen() {
        if (this.handler() instanceof BrewingStandMenu) {
            this.state = State.STAND_STEP;
            this.waitTicks = 0;
            this.openRetries = 0;
            return;
        }
        if (++this.waitTicks > GUI_TIMEOUT_TICKS) {
            if (++this.openRetries > MAX_OPEN_RETRIES || this.visitPos == null) {
                this.fail();
                return;
            }
            this.openBlock(this.visitPos);
            this.waitTicks = 0;
        }
    }

    private void tickStandStep() {
        BrewingStandMenu stand = this.brewingMenu();
        if (stand == null || this.currentJob == null || this.visitKind == null) {
            this.finishVisit();
            return;
        }
        switch (this.visitKind) {
            case START -> this.stepStart(stand);
            case ADVANCE -> this.stepAdvance(stand);
        }
    }

    /**
     * First visit of a stand (or continuation after an interruption): looks at the three potion slots
     * and resumes from the matching step instead of pulling half finished potions back into the
     * inventory.
     */
    private void stepStart(BrewingStandMenu stand) {
        BrewPotionChain.Batch batch = this.batch();
        List<Item> steps = this.brewSteps();
        int empty = 0;
        int water = 0;
        int awkward = 0;
        int preSplash = 0;
        int targetCount = 0;
        int baseOnly = 0;
        int other = 0;
        for (int slot = 0; slot < 3; slot++) {
            ItemStack stack = stand.getSlot(slot).getItem();
            if (stack.isEmpty()) {
                empty++;
            } else if (BrewPotionChain.isWaterBottle(stack)) {
                water++;
            } else if (BrewPotionChain.isAwkward(stack)) {
                awkward++;
            } else if (this.isTargetPotion(stack)) {
                targetCount++;
            } else if (this.splash() && BrewPotionChain.isNormalPotionOf(stack, batch.family(), batch.variant())) {
                preSplash++;
            } else if (BrewPotionChain.isFamilyPotion(stack, batch.family(), false)) {
                baseOnly++;
            } else {
                other++;
            }
        }
        // Unknown potions are left untouched: the stand is skipped and retried later in forever mode.
        if (other > 0) {
            this.currentJob.done = true;
            this.currentJob.skipped = true;
            this.finishVisit();
            return;
        }
        int nonEmpty = 3 - empty;
        if (nonEmpty > 0 && targetCount == nonEmpty) {
            List<Integer> slots = new ArrayList<>();
            for (int slot = 0; slot < 3; slot++) {
                if (this.isTargetPotion(stand.getSlot(slot).getItem())) {
                    slots.add(slot);
                }
            }
            if (slots.isEmpty()) {
                this.currentJob.done = true;
                this.finishVisit();
                return;
            }
            for (int slot : slots) {
                this.quickMove(slot);
            }
            return;
        }
        int startStep;
        if (water > 0 || empty == 3) {
            startStep = 0;
        } else if (awkward > 0) {
            startStep = 1;
        } else if (preSplash > 0) {
            startStep = steps.size() - 1;
        } else if (baseOnly > 0) {
            int variantIndex = steps.indexOf(BrewPotionChain.variantIngredient(batch.variant()));
            startStep = variantIndex >= 0 ? variantIndex : steps.size() - 1;
        } else {
            startStep = 0;
        }
        if (startStep == 0) {
            List<Integer> emptySlots = new ArrayList<>();
            for (int slot = 0; slot < 3; slot++) {
                if (stand.getSlot(slot).getItem().isEmpty()) {
                    emptySlots.add(slot);
                }
            }
            if (!emptySlots.isEmpty()) {
                List<Integer> bottleSlots = this.findPlayerIndices(BrewPotionChain::isWaterBottle, emptySlots.size());
                if (bottleSlots.isEmpty()) {
                    this.fetchMissing(null);
                    return;
                }
                int operations = Math.min(emptySlots.size(), bottleSlots.size());
                for (int index = 0; index < operations; index++) {
                    this.placeFromInventory(bottleSlots.get(index), emptySlots.get(index), 1);
                }
                return;
            }
        }
        if (!this.awaitFuel(this.currentJob, stand)) {
            return;
        }
        if (!stand.getSlot(INGREDIENT_SLOT).getItem().isEmpty()) {
            this.currentJob.phase = startStep;
            this.finishBrewStart();
            return;
        }
        Item ingredient = startStep >= 0 && startStep < steps.size() ? steps.get(startStep) : null;
        if (ingredient == null) {
            this.currentJob.done = true;
            this.finishVisit();
            return;
        }
        // Variant ingredients and gunpowder are topped up once the stock drops below ten.
        if ((ingredient == BrewPotionChain.variantIngredient(batch.variant()) || ingredient == Items.GUNPOWDER)
                && this.countPlayerItem(ingredient) < 10) {
            this.fetchMissing(ingredient);
            return;
        }
        int playerIndex = this.findPlayerIndex(stack -> stack.is(ingredient));
        if (playerIndex < 0) {
            this.fetchMissing(ingredient);
            return;
        }
        this.placeFromInventory(playerIndex, INGREDIENT_SLOT, 1);
        this.currentJob.phase = startStep;
        this.finishBrewStart();
    }

    /** Returns to a stand whose step should be finished: advances the timer, loads or collects. */
    private void stepAdvance(BrewingStandMenu stand) {
        StandJob job = this.currentJob;
        int brewTime = stand.getBrewingTicks();
        long now = System.currentTimeMillis();
        if (brewTime > 0) {
            if (job.lastBrewTime > 0 && job.lastBrewTime > brewTime) {
                double measured = (now - job.lastCheckMs) / (double) (job.lastBrewTime - brewTime);
                if (measured >= 20 && measured <= 500) {
                    this.tickMsEma = this.tickMsEma * 0.7 + measured * 0.3;
                }
            }
            job.lastBrewTime = brewTime;
            job.lastCheckMs = now;
            job.dueMs = now + (long) (brewTime * this.tickMsEma * 1.05);
            this.closeScreen();
            this.state = State.SCAN;
            return;
        }
        List<Item> steps = this.brewSteps();
        if (job.pendingNext) {
            Item ingredient = this.stepIngredient(job.phase);
            if (ingredient == null) {
                this.fail();
                return;
            }
            if (!this.awaitFuel(job, stand)) {
                return;
            }
            if (!stand.getSlot(INGREDIENT_SLOT).getItem().isEmpty()) {
                return;
            }
            if ((ingredient == BrewPotionChain.variantIngredient(this.batch().variant()) || ingredient == Items.GUNPOWDER)
                    && this.countPlayerItem(ingredient) < 10) {
                this.fetchMissing(ingredient);
                return;
            }
            int playerIndex = this.findPlayerIndex(stack -> stack.is(ingredient));
            if (playerIndex < 0) {
                this.fetchMissing(ingredient);
                return;
            }
            this.placeFromInventory(playerIndex, INGREDIENT_SLOT, 1);
            job.pendingNext = false;
            this.finishBrewStart();
            return;
        }
        if (!stand.getSlot(INGREDIENT_SLOT).getItem().isEmpty()) {
            // The ingredient is still there: the stand has not started yet, usually waiting for fuel.
            if (!this.awaitFuel(job, stand)) {
                return;
            }
            if (++this.waitTicks > BREW_START_TIMEOUT_TICKS) {
                this.fail();
            }
            return;
        }
        job.lastBrewTime = -1;
        job.fuelWaitTicks = 0;
        job.fuelWarned = false;
        if (job.phase < steps.size() - 1) {
            job.phase++;
            job.pendingNext = true;
            return;
        }
        List<Integer> filled = new ArrayList<>();
        for (int slot = 0; slot < 3; slot++) {
            if (!stand.getSlot(slot).getItem().isEmpty()) {
                filled.add(slot);
            }
        }
        if (!filled.isEmpty()) {
            for (int slot : filled) {
                this.quickMove(slot);
            }
            return;
        }
        job.done = true;
        job.brewing = false;
        if (this.runModeSetting.getValue() == RunMode.FOREVER) {
            // Pipeline: free the stand at once so it can be restarted while the others keep brewing.
            this.resetJob(job);
        }
        this.finishVisit();
    }

    /** @return whether fuel is available; otherwise waits, warns and eventually stops the module */
    private boolean awaitFuel(StandJob job, BrewingStandMenu stand) {
        if (stand.getFuel() > 0) {
            return true;
        }
        if (++job.fuelWaitTicks > FUEL_TIMEOUT_TICKS) {
            this.chat(Translations.ui("modules.AutoBrewer.MissingFuelTimeout"));
            this.fail();
            return false;
        }
        if (!job.fuelWarned && job.fuelWaitTicks > FUEL_WARN_TICKS) {
            job.fuelWarned = true;
            this.chat(Translations.ui("modules.AutoBrewer.MissingFuelWaiting"));
        }
        return false;
    }

    private void finishBrewStart() {
        StandJob job = this.currentJob;
        long now = System.currentTimeMillis();
        job.brewing = true;
        job.pendingNext = false;
        job.lastCheckMs = now;
        job.lastBrewTime = -1;
        job.dueMs = now + (long) (BrewPotionChain.TICKS_PER_BREW * this.tickMsEma * 1.05);
        job.fuelWaitTicks = 0;
        job.fuelWarned = false;
        this.closeScreen();
        this.state = State.SCAN;
    }

    private void finishVisit() {
        this.closeScreen();
        this.currentJob = null;
        this.visitKind = null;
        this.visitPos = null;
        this.state = State.SCAN;
    }

    // ---------------------------------------------------------------- output

    private void tickDepositGo() {
        if (this.site == null || this.site.output() == null) {
            this.fail();
            return;
        }
        if (!this.reachable(this.site.output())) {
            this.warnReach();
            return;
        }
        this.openBlock(this.site.output());
        this.state = State.DEPOSIT_OPEN;
        this.waitTicks = 0;
        this.openRetries = 0;
    }

    private void tickDepositOpen() {
        if (this.isStorageOpen()) {
            this.state = State.DEPOSIT_STEP;
            return;
        }
        if (++this.waitTicks > GUI_TIMEOUT_TICKS) {
            if (++this.openRetries > MAX_OPEN_RETRIES || this.site == null || this.site.output() == null) {
                this.fail();
                return;
            }
            this.openBlock(this.site.output());
            this.waitTicks = 0;
        }
    }

    private void tickDepositStep() {
        if (!this.isStorageOpen()) {
            this.state = State.SCAN;
            return;
        }
        AbstractContainerMenu menu = this.handler();
        if (menu == null) {
            return;
        }
        List<Integer> potionSlots = new ArrayList<>();
        for (int slot = 0; slot < INVENTORY_SIZE; slot++) {
            if (this.isProducedPotion(evernightMinecraft.player.getInventory().getItem(slot))) {
                potionSlots.add(slot);
            }
        }
        if (potionSlots.isEmpty()) {
            this.closeScreen();
            this.state = State.SCAN;
            return;
        }
        for (int slot : potionSlots) {
            this.quickMove(this.playerSlotId(menu, slot));
        }
    }

    // ---------------------------------------------------------------- one-shot cleanup

    private void startCleanup() {
        this.cleanupActive = true;
        this.cleanupIndex = 0;
        this.cleanupStandsSinceDump = 0;
        this.cleanupStands.clear();
        this.junkSamples.clear();
        this.currentJob = null;
        this.visitKind = null;
        this.visitPos = null;
        this.closeScreen();
        for (StandJob job : this.jobs) {
            this.resetJob(job);
        }
        this.state = State.CLEAN_WAIT;
        this.waitTicks = 0;
    }

    private void abortCleanup() {
        this.cleanupActive = false;
        this.cleanupStands.clear();
        this.junkSamples.clear();
        this.closeScreen();
        this.state = State.SCAN;
    }

    private void finishCleanup() {
        this.cleanupActive = false;
        this.cleanupStands.clear();
        this.junkSamples.clear();
        this.closeScreen();
        this.state = State.SCAN;
        this.cleanupSetting.setValue(false);
    }

    private void tickCleanup() {
        switch (this.state) {
            case CLEAN_WAIT -> this.tickCleanWait();
            case CLEAN_GO -> this.tickCleanGo();
            case CLEAN_OPEN -> this.tickCleanOpen();
            case CLEAN_STEP -> this.tickCleanStep();
            case JUNK_GO -> this.tickJunkGo();
            case JUNK_OPEN -> this.tickJunkOpen();
            case JUNK_STEP -> this.tickJunkStep();
            default -> this.finishCleanup();
        }
    }

    private void tickCleanWait() {
        if (this.jobs.isEmpty() || this.junkChest == null) {
            return;
        }
        this.cleanupStands.clear();
        for (StandJob job : this.jobs) {
            this.cleanupStands.add(job.pos);
        }
        this.state = State.CLEAN_GO;
        this.waitTicks = 0;
    }

    private void tickCleanGo() {
        if (this.cleanupStandsSinceDump >= CLEANUP_BATCH && !this.junkSamples.isEmpty()) {
            this.beginJunkDump();
            return;
        }
        if (this.cleanupIndex >= this.cleanupStands.size()) {
            this.beginJunkDump();
            return;
        }
        BlockPos pos = this.cleanupStands.get(this.cleanupIndex);
        if (!this.reachable(pos)) {
            this.cleanupIndex++;
            this.cleanupStandsSinceDump++;
            return;
        }
        this.openBlock(pos);
        this.state = State.CLEAN_OPEN;
        this.waitTicks = 0;
        this.openRetries = 0;
    }

    private void tickCleanOpen() {
        if (this.handler() instanceof BrewingStandMenu) {
            this.state = State.CLEAN_STEP;
            this.waitTicks = 0;
            this.openRetries = 0;
            return;
        }
        if (++this.waitTicks > GUI_TIMEOUT_TICKS) {
            this.cleanupIndex++;
            this.cleanupStandsSinceDump++;
            this.state = State.CLEAN_GO;
            this.waitTicks = 0;
            this.openRetries = 0;
        }
    }

    private void tickCleanStep() {
        BrewingStandMenu stand = this.brewingMenu();
        if (stand == null) {
            this.closeScreen();
            this.cleanupIndex++;
            this.cleanupStandsSinceDump++;
            this.state = State.CLEAN_GO;
            return;
        }
        if (this.freeSlots() <= 0 && !this.junkSamples.isEmpty()) {
            this.closeScreen();
            this.beginJunkDump();
            return;
        }
        boolean cleared = false;
        // Ingredient slot first, then all three potion slots. The fuel slot is never touched.
        ItemStack ingredient = stand.getSlot(INGREDIENT_SLOT).getItem();
        if (!ingredient.isEmpty()) {
            this.addJunk(ingredient);
            this.quickMove(INGREDIENT_SLOT);
            cleared = true;
        }
        for (int slot = 0; slot < 3; slot++) {
            ItemStack stack = stand.getSlot(slot).getItem();
            if (stack.isEmpty()) {
                continue;
            }
            this.addJunk(stack);
            this.quickMove(slot);
            cleared = true;
        }
        if (cleared) {
            return;
        }
        this.closeScreen();
        this.cleanupIndex++;
        this.cleanupStandsSinceDump++;
        this.state = State.CLEAN_GO;
    }

    private void beginJunkDump() {
        if (this.junkSamples.isEmpty()) {
            this.afterDump();
            return;
        }
        if (this.junkChest == null) {
            this.junkSamples.clear();
            this.afterDump();
            return;
        }
        this.state = State.JUNK_GO;
        this.waitTicks = 0;
        this.openRetries = 0;
    }

    private void afterDump() {
        this.cleanupStandsSinceDump = 0;
        if (this.cleanupIndex >= this.cleanupStands.size()) {
            this.finishCleanup();
        } else {
            this.state = State.CLEAN_GO;
        }
    }

    private void tickJunkGo() {
        if (this.junkChest == null) {
            this.junkSamples.clear();
            this.afterDump();
            return;
        }
        if (!this.reachable(this.junkChest)) {
            this.junkSamples.clear();
            this.afterDump();
            return;
        }
        this.openBlock(this.junkChest);
        this.state = State.JUNK_OPEN;
        this.waitTicks = 0;
        this.openRetries = 0;
    }

    private void tickJunkOpen() {
        if (this.isStorageOpen()) {
            this.state = State.JUNK_STEP;
            this.waitTicks = 0;
            this.openRetries = 0;
            return;
        }
        if (++this.waitTicks > GUI_TIMEOUT_TICKS) {
            if (++this.openRetries > MAX_OPEN_RETRIES) {
                this.junkSamples.clear();
                this.afterDump();
                return;
            }
            this.openBlock(this.junkChest);
            this.waitTicks = 0;
        }
    }

    private void tickJunkStep() {
        if (!this.isStorageOpen()) {
            this.junkSamples.clear();
            this.afterDump();
            return;
        }
        AbstractContainerMenu menu = this.handler();
        if (menu == null) {
            return;
        }
        List<Integer> slots = new ArrayList<>();
        for (int slot = 0; slot < INVENTORY_SIZE; slot++) {
            ItemStack stack = evernightMinecraft.player.getInventory().getItem(slot);
            if (!stack.isEmpty() && this.findJunkSample(stack) != null) {
                slots.add(slot);
            }
        }
        if (slots.isEmpty()) {
            this.closeScreen();
            this.junkSamples.clear();
            this.afterDump();
            return;
        }
        for (int slot : slots) {
            ItemStack stack = evernightMinecraft.player.getInventory().getItem(slot);
            ItemStack sample = this.findJunkSample(stack);
            if (sample == null) {
                continue;
            }
            int count = stack.getCount();
            this.quickMove(this.playerSlotId(menu, slot));
            sample.setCount(Math.max(0, sample.getCount() - count));
            if (sample.getCount() <= 0) {
                this.junkSamples.remove(sample);
            }
        }
    }

    private void addJunk(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        for (ItemStack sample : this.junkSamples) {
            if (ItemStack.isSameItemSameComponents(sample, stack)) {
                sample.setCount(sample.getCount() + stack.getCount());
                return;
            }
        }
        this.junkSamples.add(stack.copy());
    }

    private ItemStack findJunkSample(ItemStack stack) {
        for (ItemStack sample : this.junkSamples) {
            if (sample.getCount() <= 0) {
                continue;
            }
            if (ItemStack.isSameItemSameComponents(sample, stack)) {
                return sample;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- arm length

    private void warnReach() {
        if (++this.reachWarnTicks > REACH_TIMEOUT_TICKS) {
            this.fail();
        }
    }

    /**
     * Checks the distance from the eyes to the closest point of the block box against the smaller of
     * the fixed arm length and the interaction range the server sent, so the client never believes it
     * can reach something the server rejects.
     */
    private boolean reachable(BlockPos pos) {
        if (evernightMinecraft.player == null || pos == null) {
            return false;
        }
        double range = Math.min(REACH, evernightMinecraft.player.blockInteractionRange());
        double limit = Math.max(1.0, range - 0.05);
        Vec3 eye = evernightMinecraft.player.getEyePosition();
        double dx = Math.max(Math.max(pos.getX() - eye.x, 0.0), eye.x - (pos.getX() + 1.0));
        double dy = Math.max(Math.max(pos.getY() - eye.y, 0.0), eye.y - (pos.getY() + 1.0));
        double dz = Math.max(Math.max(pos.getZ() - eye.z, 0.0), eye.z - (pos.getZ() + 1.0));
        return dx * dx + dy * dy + dz * dz <= limit * limit;
    }

    // ---------------------------------------------------------------- scanning

    /** Rescans the world: every stand within reach, the output container and all frame marked ones. */
    private void scan() {
        if (evernightMinecraft.player == null || evernightMinecraft.level == null) {
            return;
        }
        BlockPos playerPos = evernightMinecraft.player.blockPosition();
        int cubeRadius = (int) Math.ceil(MARKER_RANGE);
        List<BlockPos> standCandidates = new ArrayList<>();
        List<BlockPos> barrelCandidates = new ArrayList<>();
        List<BlockPos> shulkerCandidates = new ArrayList<>();
        List<BlockPos> chestCandidates = new ArrayList<>();
        BlockPos minimum = playerPos.offset(-cubeRadius, -cubeRadius, -cubeRadius);
        BlockPos maximum = playerPos.offset(cubeRadius, cubeRadius, cubeRadius);
        for (BlockPos cursor : BlockPos.betweenClosed(minimum, maximum)) {
            BlockState blockState = evernightMinecraft.level.getBlockState(cursor);
            Block block = blockState.getBlock();
            if (block == Blocks.BREWING_STAND) {
                standCandidates.add(cursor.immutable());
            } else if (block == Blocks.BARREL) {
                barrelCandidates.add(cursor.immutable());
            } else if (block instanceof ShulkerBoxBlock) {
                shulkerCandidates.add(cursor.immutable());
            } else if (block == Blocks.CHEST || block == Blocks.TRAPPED_CHEST) {
                chestCandidates.add(cursor.immutable());
            }
        }
        List<BlockPos> stands = nearestTo(playerPos, standCandidates, REACH);
        List<BlockPos> storageCandidates = new ArrayList<>(barrelCandidates);
        storageCandidates.addAll(shulkerCandidates);
        List<BlockPos> outputCandidates = new ArrayList<>(chestCandidates);
        outputCandidates.addAll(shulkerCandidates);
        List<BlockPos> outputs = nearestTo(playerPos, outputCandidates, REACH);
        BlockPos output = outputs.isEmpty() ? null : outputs.get(0);

        this.exhaustedItems.clear();
        this.exhaustedWater = false;
        Map<Item, BlockPos> materials = new HashMap<>();
        BlockPos waterBarrel = null;
        BlockPos junkChestFound = null;
        AABB markerBox = new AABB(playerPos).inflate(MARKER_RANGE);
        for (ItemFrame frame : evernightMinecraft.level.getEntitiesOfClass(ItemFrame.class, markerBox)) {
            if (frame.position().distanceToSqr(evernightMinecraft.player.position()) > MARKER_RANGE * MARKER_RANGE) {
                continue;
            }
            ItemStack marker = frame.getItem();
            if (marker.isEmpty()) {
                continue;
            }
            BlockPos anchor = frame.getPos();
            if (marker.is(Items.ROTTEN_FLESH)) {
                BlockPos found = firstOrNull(nearestTo(anchor, chestCandidates, MARKER_RANGE));
                junkChestFound = closer(junkChestFound, found, anchor);
                continue;
            }
            if (BrewPotionChain.isWaterBottle(marker)) {
                BlockPos found = firstOrNull(nearestTo(anchor, barrelCandidates, MARKER_RANGE));
                waterBarrel = closer(waterBarrel, found, anchor);
                continue;
            }
            boolean handled = false;
            for (Item material : BrewPotionChain.MATERIAL_MARKERS) {
                if (!marker.is(material)) {
                    continue;
                }
                handled = true;
                BlockPos found = firstOrNull(nearestTo(anchor, storageCandidates, MARKER_RANGE));
                if (found == null) {
                    continue;
                }
                BlockPos best = closer(materials.get(material), found, anchor);
                if (best != null) {
                    materials.put(material, best);
                }
            }
            // Common mistake: a turtle scute frame is not a brewing material, but it still marks the
            // container of the turtle helmet when no proper frame is present.
            if (!handled && marker.is(Items.TURTLE_SCUTE) && !materials.containsKey(Items.TURTLE_HELMET)) {
                BlockPos found = firstOrNull(nearestTo(anchor, storageCandidates, MARKER_RANGE));
                if (found != null) {
                    materials.put(Items.TURTLE_HELMET, found);
                }
            }
        }
        this.site = new Site(waterBarrel, materials, output);
        this.junkChest = junkChestFound;
        if (this.jobs.isEmpty()) {
            for (BlockPos pos : stands) {
                this.jobs.add(new StandJob(pos));
            }
        }
        if (this.runModeSetting.getValue() == RunMode.FOREVER) {
            for (StandJob job : this.jobs) {
                if (job.skipped && !job.brewing) {
                    job.skipped = false;
                    job.done = false;
                }
            }
        }
    }

    private static List<BlockPos> nearestTo(BlockPos anchor, List<BlockPos> candidates, double radius) {
        List<BlockPos> result = new ArrayList<>();
        double radiusSqr = radius * radius;
        for (BlockPos candidate : candidates) {
            if (anchor.distSqr(candidate) <= radiusSqr) {
                result.add(candidate);
            }
        }
        result.sort(Comparator.comparingDouble(anchor::distSqr));
        return result;
    }

    private static BlockPos firstOrNull(List<BlockPos> positions) {
        return positions.isEmpty() ? null : positions.get(0);
    }

    private static BlockPos closer(BlockPos current, BlockPos candidate, BlockPos anchor) {
        if (current == null) {
            return candidate;
        }
        if (candidate == null) {
            return current;
        }
        return anchor.distSqr(current) <= anchor.distSqr(candidate) ? current : candidate;
    }

    // ---------------------------------------------------------------- interaction

    /**
     * Opens a container block. The first try casts a vanilla outline ray from the eyes to the block
     * centre, exactly like a player looking at it; retries walk over the faces pointing at the player
     * and never use the bottom face. The hit point is computed from the block outline shape so small
     * models such as brewing stands are not missed.
     */
    private void openBlock(BlockPos pos) {
        if (evernightMinecraft.player == null || evernightMinecraft.level == null || pos == null) {
            return;
        }
        if (evernightMinecraft.screen != null) {
            return;
        }
        if (this.openRetries <= 0) {
            BlockHitResult hit = this.raycastAt(pos);
            if (hit != null) {
                this.sendOpenInteraction(hit);
                return;
            }
        }
        List<Direction> faces = this.containerFaces(pos);
        if (faces.isEmpty()) {
            return;
        }
        Direction side = faces.get(Math.floorMod(this.openRetries, faces.size()));
        Vec3 hitPosition = this.faceHitPosition(pos, side);
        if (hitPosition == null) {
            return;
        }
        this.sendOpenInteraction(new BlockHitResult(hitPosition, side, pos, false));
    }

    private void sendOpenInteraction(BlockHitResult hitResult) {
        float[] angles = RotationManager.getRotationsToPosition(hitResult.getLocation());
        boolean onGround = evernightMinecraft.player.onGround();
        PacketSender.sendRotation(angles, onGround);
        PacketSender.sendUseItemOn(InteractionHand.MAIN_HAND, hitResult);
        PacketSender.sendSwing(InteractionHand.MAIN_HAND);
    }

    /** @return the vanilla outline hit on the target block, or {@code null} when it is obstructed */
    private BlockHitResult raycastAt(BlockPos pos) {
        if (evernightMinecraft.player == null || evernightMinecraft.level == null) {
            return null;
        }
        Vec3 eye = evernightMinecraft.player.getEyePosition();
        Vec3 center = Vec3.atCenterOf(pos);
        Vec3 direction = center.subtract(eye);
        double length = direction.length();
        if (length < 0.01) {
            return null;
        }
        Vec3 end = eye.add(direction.scale((length + 1.0) / length));
        BlockHitResult hit = evernightMinecraft.level.clip(new ClipContext(
                eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, evernightMinecraft.player));
        return hit.getBlockPos().equals(pos) ? hit : null;
    }

    /** Candidate faces ordered by how much they point at the player, blocked faces last, no bottom. */
    private List<Direction> containerFaces(BlockPos pos) {
        List<Direction> faces = new ArrayList<>(List.of(
                Direction.UP, Direction.EAST, Direction.WEST, Direction.SOUTH, Direction.NORTH));
        Vec3 eye = evernightMinecraft.player.getEyePosition();
        Vec3 towardEye = eye.subtract(Vec3.atCenterOf(pos));
        if (towardEye.lengthSqr() < 1.0E-6) {
            towardEye = new Vec3(0.0, 1.0, 0.0);
        }
        Vec3 direction = towardEye.normalize();
        faces.sort(Comparator.comparingDouble(face -> -face.getUnitVec3().dot(direction)));
        List<Direction> free = new ArrayList<>();
        List<Direction> blocked = new ArrayList<>();
        for (Direction face : faces) {
            BlockPos neighbour = pos.offset(face.getStepX(), face.getStepY(), face.getStepZ());
            if (evernightMinecraft.level.getBlockState(neighbour).getCollisionShape(
                    evernightMinecraft.level, neighbour).isEmpty()) {
                free.add(face);
            } else {
                blocked.add(face);
            }
        }
        free.addAll(blocked);
        return free;
    }

    /** Hit point in the middle of one face of the block outline shape, inside the interaction range. */
    private Vec3 faceHitPosition(BlockPos pos, Direction side) {
        AABB box;
        try {
            VoxelShape shape = evernightMinecraft.level.getBlockState(pos).getShape(evernightMinecraft.level, pos);
            AABB bounds = shape.isEmpty() ? null : shape.bounds().move(pos);
            if (bounds == null || bounds.getXsize() < 0.05 || bounds.getYsize() < 0.05 || bounds.getZsize() < 0.05) {
                box = new AABB(pos);
            } else {
                box = bounds;
            }
        } catch (RuntimeException invalidShape) {
            box = new AABB(pos);
        }
        double x = (box.minX + box.maxX) * 0.5;
        double y = (box.minY + box.maxY) * 0.5;
        double z = (box.minZ + box.maxZ) * 0.5;
        double epsilon = 0.001;
        Vec3 hitPosition = switch (side) {
            case UP -> new Vec3(x, box.maxY - epsilon, z);
            case DOWN -> new Vec3(x, box.minY + epsilon, z);
            case NORTH -> new Vec3(x, y, box.minZ + epsilon);
            case SOUTH -> new Vec3(x, y, box.maxZ - epsilon);
            case WEST -> new Vec3(box.minX + epsilon, y, z);
            case EAST -> new Vec3(box.maxX - epsilon, y, z);
        };
        double range = Math.min(REACH, evernightMinecraft.player.blockInteractionRange());
        if (range > 0 && hitPosition.distanceToSqr(evernightMinecraft.player.getEyePosition()) > range * range) {
            return null;
        }
        return hitPosition;
    }

    // ---------------------------------------------------------------- menu helpers

    private AbstractContainerMenu handler() {
        return evernightMinecraft.player == null ? null : evernightMinecraft.player.containerMenu;
    }

    private BrewingStandMenu brewingMenu() {
        return this.handler() instanceof BrewingStandMenu stand ? stand : null;
    }

    private boolean isContainerOpen() {
        if (evernightMinecraft.player == null || evernightMinecraft.screen == null) {
            return false;
        }
        if (!(evernightMinecraft.screen instanceof AbstractContainerScreen<?>)) {
            return false;
        }
        AbstractContainerMenu menu = this.handler();
        return menu != null && menu != evernightMinecraft.player.inventoryMenu;
    }

    private boolean isStorageOpen() {
        return this.isContainerOpen() && !(this.handler() instanceof BrewingStandMenu);
    }

    private boolean stateExpectsGui() {
        return switch (this.state) {
            case SUPPLY_OPEN, SUPPLY_TAKE, STAND_OPEN, STAND_STEP, DEPOSIT_OPEN, DEPOSIT_STEP,
                 CLEAN_OPEN, CLEAN_STEP, JUNK_OPEN, JUNK_STEP -> true;
            default -> false;
        };
    }

    private void closeScreen() {
        if (evernightMinecraft.player != null && evernightMinecraft.screen != null) {
            ContainerInteractionUtils.closeScreen();
            this.closeWait = 3;
        }
    }

    private void click(int slot, int button, ClickType clickType) {
        if (evernightMinecraft.player == null || evernightMinecraft.gameMode == null) {
            return;
        }
        InventoryUtils.clickSlot(slot, button, clickType);
    }

    private void quickMove(int slot) {
        this.click(slot, 0, ClickType.QUICK_MOVE);
    }

    private int playerSlotId(AbstractContainerMenu menu, int playerIndex) {
        if (menu == null) {
            return -1;
        }
        int start = menu.slots.size() - INVENTORY_SIZE;
        if (start < 0) {
            return -1;
        }
        return playerIndex < 9 ? start + 27 + playerIndex : start + playerIndex - 9;
    }

    private void placeFromInventory(int playerIndex, int targetSlot, int count) {
        AbstractContainerMenu menu = this.handler();
        if (menu == null) {
            return;
        }
        int from = this.playerSlotId(menu, playerIndex);
        if (from < 0) {
            return;
        }
        this.click(from, 0, ClickType.PICKUP);
        for (int index = 0; index < count; index++) {
            this.click(targetSlot, 1, ClickType.PICKUP);
        }
        this.click(from, 0, ClickType.PICKUP);
    }

    // ---------------------------------------------------------------- inventory helpers

    private int countTarget(Item item) {
        return item == null
                ? this.countPlayer(BrewPotionChain::isWaterBottle)
                : this.countPlayerItem(item);
    }

    private int countPlayer(Predicate<ItemStack> filter) {
        int count = 0;
        for (int slot = 0; slot < INVENTORY_SIZE; slot++) {
            ItemStack stack = evernightMinecraft.player.getInventory().getItem(slot);
            if (!stack.isEmpty() && filter.test(stack)) {
                count += stack.getCount();
            }
        }
        return count;
    }

    private int countPlayerItem(Item item) {
        return this.countPlayer(stack -> stack.is(item));
    }

    private int freeSlots() {
        int empty = 0;
        for (int slot = 0; slot < INVENTORY_SIZE; slot++) {
            if (evernightMinecraft.player.getInventory().getItem(slot).isEmpty()) {
                empty++;
            }
        }
        return empty;
    }

    private int findPlayerIndex(Predicate<ItemStack> filter) {
        for (int slot = 0; slot < INVENTORY_SIZE; slot++) {
            ItemStack stack = evernightMinecraft.player.getInventory().getItem(slot);
            if (!stack.isEmpty() && filter.test(stack)) {
                return slot;
            }
        }
        return -1;
    }

    private List<Integer> findPlayerIndices(Predicate<ItemStack> filter, int maximum) {
        List<Integer> result = new ArrayList<>();
        for (int slot = 0; slot < INVENTORY_SIZE && result.size() < maximum; slot++) {
            ItemStack stack = evernightMinecraft.player.getInventory().getItem(slot);
            if (!stack.isEmpty() && filter.test(stack)) {
                result.add(slot);
            }
        }
        return result;
    }

    private boolean isTargetPotion(ItemStack stack) {
        BrewPotionChain.Batch batch = this.batch();
        return BrewPotionChain.isTargetPotion(stack, batch.family(), batch.variant(), this.splash());
    }

    private boolean isProducedPotion(ItemStack stack) {
        return this.isTargetPotion(stack);
    }

    // ---------------------------------------------------------------- feedback

    private void notifyMissingMaterial(String materialName, String reason) {
        this.chat(Translations.format("modules.AutoBrewer.MissingMaterial", materialName, reason));
    }

    private void chat(String message) {
        ChatUtils.printChat(Component.literal(message), ChatUtils.moduleSignature(this));
    }

    private static String displayName(Item item) {
        return new ItemStack(item).getHoverName().getString();
    }

    private static String waterBottleName() {
        return PotionContents.createItemStack(Items.POTION, Potions.WATER).getHoverName().getString();
    }
}
