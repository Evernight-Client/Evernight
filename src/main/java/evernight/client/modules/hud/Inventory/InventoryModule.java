package evernight.client.modules.hud.Inventory;

import com.mojang.blaze3d.vertex.PoseStack;
import evernight.client.ClientAccess;
import evernight.client.modules.HudWidgetModule;
import evernight.client.render.*;
import evernight.client.render.text.Translations;
import evernight.client.settings.options.ListFilterMode;
import evernight.client.utils.core.FloatAnimation;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ItemLike;

import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.Map.Entry;
import java.util.function.Function;
import java.util.function.Predicate;
import evernight.client.render.color.ColorUtils;
import evernight.client.render.font.FontRenderer;
import evernight.client.render.gui.GuiCorners;
import evernight.client.render.gui.GuiDrawUtils;
import evernight.client.render.hud.ResizableHudWidgetRenderer;
import evernight.client.render.shader.PostProcessShaderPass;
import evernight.client.render.shader.RenderTargetUtils;
import evernight.client.render.util.RenderUtils;
import evernight.client.settings.core.Setting;
import evernight.client.settings.types.BooleanSetting;
import evernight.client.settings.types.ColorSetting;
import evernight.client.settings.types.EnumSetting;
import evernight.client.settings.types.NumberSetting;
import evernight.client.settings.types.RegistrySetSetting;

public class InventoryModule extends HudWidgetModule {
    /** Z layer of the item decorations; the icons render at z=150, vanilla decorations at 200. */
    private static final float DECORATION_DEPTH = 200.0F;
    private final Setting<ListFilterMode> selectionSetting;
    private final Setting<Set<Item>> itemsSetting;
    private final Setting<Boolean> hideEmptySetting;
    private final Setting<Integer> rowsSetting;
    private final Setting<Color> backgroundSetting;
    private final Setting<Color> outlineSetting;
    private final FloatAnimation visibilityAnimation;
    private boolean lastStackWasBlockItem;

    public InventoryModule() {
        super("Inventory");
        this.selectionSetting = this.add(new EnumSetting<>("Selection", ListFilterMode.ANY));
        this.itemsSetting = this.add(new RegistrySetSetting<>("Items", BuiltInRegistries.ITEM));
        this.hideEmptySetting = this.add(new BooleanSetting("HideEmpty", true));
        this.rowsSetting = this.add(new NumberSetting<>(
                "Rows", 9, 1,
                9));
        this.backgroundSetting = this.add(new ColorSetting("Background", new Color(
                10, 10, 10, 50)));
        this.outlineSetting = this.add(new ColorSetting("Outline", new Color(
                10, 10, 10, 100)));
        this.visibilityAnimation = new FloatAnimation();
        Setting<?> settingForVisibility = this.itemsSetting;
        Predicate showForFilteredSelection = setting -> {
            Setting<ListFilterMode> selectionForVisibility = this.selectionSetting;
            return selectionForVisibility.getValue() != ListFilterMode.ANY;
        };
        settingForVisibility.addVisibilityPredicate(showForFilteredSelection);
        settingForVisibility = this.rowsSetting;
        showForFilteredSelection = setting -> {
            Setting<ListFilterMode> selectionForVisibility = this.selectionSetting;
            return selectionForVisibility.getValue() != ListFilterMode.ANY;
        };
        settingForVisibility.addVisibilityPredicate(showForFilteredSelection);
        ResizableHudWidgetRenderer widget = new ResizableHudWidgetRenderer(this);
        widget.enableResizing(this);
        this.setRenderer(widget);
    }

    private Collection getDisplayedStacks() {
        Setting<ListFilterMode> selectionOption = this.selectionSetting;
        Collection stacks;
        if (selectionOption.getValue() == ListFilterMode.ANY) {
            stacks = this.getSlotStacks();
        } else {
            stacks = this.getSelectedItemTotals();
        }
        return stacks;
    }

    private Collection getSlotStacks() {
        ArrayList stacks = new ArrayList();
        LocalPlayer player = ClientAccess.evernightMinecraft.player;
        Inventory inventory = player.getInventory();
        NonNullList inventorySlots = inventory.getNonEquipmentItems();
        int index = 0;
        while (true) {
            int slotCount = inventorySlots.size();
            if (index >= slotCount - 9) {
                return stacks;
            }
            int slotIndex = index + 9;
            stacks.add(inventorySlots.get(slotIndex));
            index++;
        }
    }

    private Collection getSelectedItemTotals() {
        HashMap itemCounts = new HashMap();
        LocalPlayer player = ClientAccess.evernightMinecraft.player;
        Iterator stacks = player.getInventory().iterator();
        while (stacks.hasNext()) {
            ItemStack stack = (ItemStack) stacks.next();
            Item item = stack.getItem();
            if (!stack.isEmpty()) {
                Setting<ListFilterMode> selectionOption = this.selectionSetting;
                ListFilterMode selectionMode = selectionOption.getValue();
                Setting<Set<Item>> itemsOption = this.itemsSetting;
                if (ListFilterMode.matches(selectionMode, item, itemsOption)) {
                    byte zeroCount = 0;
                    Integer previousCount = (Integer) itemCounts.getOrDefault(item, Integer.valueOf(zeroCount));
                    int previousCountValue = previousCount;
                    int totalCount = previousCountValue + stack.getCount();
                    itemCounts.put(item, totalCount);
                }
            }
        }
        return itemCounts.entrySet().stream().map((Function<Entry, ItemStack>) entry -> {
            return new ItemStack((ItemLike) entry.getKey(), (Integer) entry.getValue());
        }).sorted(Comparator.comparing((Function<ItemStack, String>) stack -> {
            Item item = stack.getItem();
            return item.getDescriptionId();
        })).toList();
    }

    private String formatStackCount(ItemStack stack) {
        int thresholdCount = stack.getCount();
        if (thresholdCount > (int) (9999L)) {
            return Translations.ui("modules.Inventory.AboveTenThousand");
        } else {
            thresholdCount = stack.getCount();
            if (thresholdCount > 999) {
                Object[] formatArguments = new Object[1];
                float countAsFloat = stack.getCount();
                float countInThousands = countAsFloat / 1000.0F;
                formatArguments[0] = countInThousands;
                String countFormat = Translations.ui("modules.Inventory.ThousandsFormat");
                return countFormat.formatted(formatArguments);
            } else {
                int count = stack.getCount();
                return String.valueOf(count);
            }
        }
    }

    private boolean isEmpty() {
        Iterator stacks = this.getDisplayedStacks().iterator();
        while (stacks.hasNext()) {
            ItemStack stack = (ItemStack) stacks.next();
            if (!stack.isEmpty()) {
                Setting<ListFilterMode> selectionOption = this.selectionSetting;
                ListFilterMode selectionMode = selectionOption.getValue();
                Item item = stack.getItem();
                Setting<Set<Item>> itemsOption = this.itemsSetting;
                if (ListFilterMode.matches(selectionMode, item, itemsOption)) {
                    return false;
                }
            }
        }
        return true;
    }

    @Override
    public float[] calculateDimensions() {
        Setting<ListFilterMode> sizeSelectionOption = this.selectionSetting;
        float selectedSlotSize;
        if (sizeSelectionOption.getValue() == ListFilterMode.ANY) {
            selectedSlotSize = 18.0F;
        } else {
            selectedSlotSize = 20.0F;
        }
        float slotSize = selectedSlotSize;
        Setting<ListFilterMode> layoutSelectionOption = this.selectionSetting;
        if (layoutSelectionOption.getValue() != ListFilterMode.ANY) {
            Setting<Integer> rowsOption = this.rowsSetting;
            Integer configuredColumns = rowsOption.getValue();
            int maximumColumns = configuredColumns;
            int stackCount = this.getDisplayedStacks().size();
            byte minimumColumns = 1;
            float columnCount = Mth.clamp(stackCount, minimumColumns, maximumColumns);
            double fractionalRows = (float) stackCount / maximumColumns;
            double roundedRows = Math.ceil(fractionalRows);
            float rowCount = (float) Math.max(roundedRows, 1.0D);
            int dimensionCount = 2;
            float[] selectedDimensions = new float[dimensionCount];
            selectedDimensions[0] = slotSize * columnCount;
            selectedDimensions[1] = slotSize * rowCount;
            return selectedDimensions;
        } else {
            int dimensionCount = 2;
            float[] slotDimensions = new float[dimensionCount];
            slotDimensions[0] = slotSize * 9.0F;
            slotDimensions[1] = slotSize * 3.0F;
            return slotDimensions;
        }
    }

    @Override
    public void renderContent(PoseStack poses) {
        Setting<ListFilterMode> strideSelectionOption = this.selectionSetting;
        int slotStride;
        if (strideSelectionOption.getValue() == ListFilterMode.ANY) {
            slotStride = 18;
        } else {
            slotStride = 20;
        }
        Setting<ListFilterMode> paddingSelectionOption = this.selectionSetting;
        float selectedPadding;
        if (paddingSelectionOption.getValue() == ListFilterMode.ANY) {
            selectedPadding = 0.5F;
        } else {
            selectedPadding = 1.5F;
        }
        float contentPadding = selectedPadding;
        Setting<Integer> rowsOption = this.rowsSetting;
        Integer configuredColumns = rowsOption.getValue();
        int columns = configuredColumns;
        Setting<ListFilterMode> layoutSelectionOption = this.selectionSetting;
        if (layoutSelectionOption.getValue() == ListFilterMode.ANY) {
            columns = 9;
        }
        FloatAnimation animationForTarget = this.visibilityAnimation;
        boolean hasItems = !this.isEmpty();
        animationForTarget.setTarget(hasItems, 200L);
        FloatAnimation animationForOpacity = this.visibilityAnimation;
        float opacity = animationForOpacity.getValue();
        Setting<Boolean> hideEmptyOption = this.hideEmptySetting;
        Boolean hideEmpty = hideEmptyOption.getValue();
        if (!hideEmpty) {
            opacity = 1.0F;
        }
        Setting<Color> backgroundOption = this.backgroundSetting;
        Color background = backgroundOption.getValue();
        Setting<Color> backgroundAlphaOption = this.backgroundSetting;
        Color backgroundForAlpha = backgroundAlphaOption.getValue();
        float backgroundAlpha = backgroundForAlpha.getAlpha();
        Color backgroundColor = ColorUtils.withAlpha(background, backgroundAlpha / 255.0F * opacity);
        Setting<Color> outlineOption = this.outlineSetting;
        Color outline = outlineOption.getValue();
        Setting<Color> outlineAlphaOption = this.outlineSetting;
        Color outlineForAlpha = outlineAlphaOption.getValue();
        float outlineAlpha = outlineForAlpha.getAlpha();
        Color outlineColor = ColorUtils.withAlpha(outline, outlineAlpha / 255.0F * opacity);
        float[] dimensions = this.calculateDimensions();
        GuiCorners.fill(poses, 0.0F, 0.0F, dimensions[0], dimensions[1], backgroundColor.hashCode(),
                GuiCorners.Target.HUD);
        float outlineX = -1.0F;
        GuiCorners.outline(poses, outlineX, -1.0F, dimensions[0], dimensions[1], outlineColor,
                GuiCorners.Target.HUD);
        GuiDrawUtils.flush();
        RenderUtils.clearColor(PostProcessShaderPass.POST_TARGET, Color.black);
        RenderUtils.clearDepth(PostProcessShaderPass.POST_TARGET);
        RenderTargetUtils.overrideRenderTargets(PostProcessShaderPass.POST_TARGET);
        List<ItemStack> stacks = List.copyOf(this.getDisplayedStacks());
        poses.pushPose();
        float contentDepth = 0.0F;
        poses.translate(contentPadding, contentPadding, contentDepth);
        for (int displayIndex = 0; displayIndex < stacks.size(); displayIndex++) {
            ItemStack stack = stacks.get(displayIndex);
            int x = displayIndex % columns * slotStride;
            int y = displayIndex / columns * slotStride;
            this.renderStackItem(poses, stack, x, y);
        }
        // Icons are submitted to the game's submit-node storage and only rasterized by
        // flushEntities. Flush them before the decorations are drawn, otherwise the icons are
        // painted over the count labels and the numbers end up hidden behind the sprites.
        RenderUtils.INSTANCE.flushEntities();
        // Items render at z=150 here (see GuiDrawUtils.drawItem), and the vanilla font batch is
        // depth tested. Lift the decorations to the vanilla item-decoration layer so they pass the
        // depth test instead of being rejected by the icons drawn before them.
        poses.pushPose();
        poses.translate(0.0F, 0.0F, DECORATION_DEPTH);
        for (int displayIndex = 0; displayIndex < stacks.size(); displayIndex++) {
            ItemStack stack = stacks.get(displayIndex);
            int x = displayIndex % columns * slotStride;
            int y = displayIndex / columns * slotStride;
            String countText = this.formatStackCount(stack);
            this.renderStackDecorations(poses, stack, countText, x, y);
        }
        poses.popPose();
        poses.popPose();
        RenderUtils.INSTANCE.flushEntities();
        RenderTargetUtils.restoreRenderTargets();
        RenderUtils.clearDepth(PostProcessShaderPass.POST_TARGET);
        RenderUtils.blitToMain(PostProcessShaderPass.POST_TARGET);
    }

    private void renderStackItem(PoseStack poses, ItemStack stack, int x, int y) {
        boolean blockItem = stack.getItem() instanceof BlockItem;
        if (blockItem != this.lastStackWasBlockItem) {
            RenderUtils.INSTANCE.flushEntities();
        }
        this.lastStackWasBlockItem = blockItem;
        GuiDrawUtils.drawItem(poses, stack, x, y, 0.0F, false);
    }

    private void renderStackDecorations(PoseStack poses, ItemStack stack, String countText, int x, int y) {
        Setting<ListFilterMode> selectionOption = this.selectionSetting;
        if (selectionOption.getValue() == ListFilterMode.ANY) {
            GuiDrawUtils.drawDurabilityBar(poses, stack, x, y);
        }
        GuiDrawUtils.drawItemCooldown(poses, stack, x, y);
        if (stack.getCount() > 1) {
            FontRenderer textRenderer = FontRenderer.INSTANCE;
            float countX = x + 17 - FontRenderer.INSTANCE.getWidth(countText);
            textRenderer.drawWithShadow(poses, countText, countX, y + 9, Color.white);
        }
    }
}
