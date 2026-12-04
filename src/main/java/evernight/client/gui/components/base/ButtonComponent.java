package evernight.client.gui.components.base;

import com.mojang.blaze3d.vertex.PoseStack;
import evernight.client.gui.panels.Panel;
import evernight.client.render.*;
import evernight.client.render.text.Translations;

import java.awt.*;
import java.util.function.Supplier;
import evernight.client.render.color.Catppuccin;
import evernight.client.render.color.ColorUtils;
import evernight.client.render.font.FontRenderer;
import evernight.client.render.gui.GuiCorners;

public class ButtonComponent extends AbstractComponent {
    private final Supplier<String> labelSupplier;
    private final boolean translateLabel;
    private boolean hoverOffsetEnabled;

    /**
     * @param translateLabel when {@code true} the label is treated as an {@code evernight.ui.*} key suffix;
     *                       when {@code false} it is drawn verbatim (use it for already-resolved text such as
     *                       translated sound names or user-supplied file names)
     */
    public ButtonComponent(Panel parentPanel, Supplier<String> labelSupplier, boolean translateLabel) {
        super(parentPanel, 0);
        this.labelSupplier = labelSupplier;
        this.translateLabel = translateLabel;
    }

    public ButtonComponent(Panel parentPanel, Supplier<String> labelSupplier) {
        this(parentPanel, labelSupplier, true);
    }

    public ButtonComponent(Panel parentPanel, String label, boolean translateLabel) {
        super(parentPanel, 0);
        this.labelSupplier = () -> label;
        this.translateLabel = translateLabel;
    }

    public ButtonComponent(Panel parentPanel, String label) {
        this(parentPanel, label, true);
    }

    @Override
    public void render(PoseStack poseStack, double mouseX, double mouseY) {
        String[] lines = this.getLabel().split("\n");
        for (int lineIndex = 0; lineIndex < lines.length; lineIndex++) {
            float hoverOffset = this.hoverOffsetEnabled && this.isMouseOver(mouseX, mouseY) ? 1.0F : 0.0F;
            String text = this.translateLabel ? Translations.ui(lines[lineIndex]) : lines[lineIndex];
            FontRenderer.INSTANCE.drawWithShadow(poseStack, text, this.panel.getX()
                    + (3), this.panel.getY() + this.yOffset + this.getTextYOffset() + lineIndex
                    * FontRenderer.INSTANCE.getHeight() + 1.0F - hoverOffset, Catppuccin.TEXT);
        }
        super.render(poseStack, mouseX, mouseY);
    }

    @Override
    public int getHeight() {
        return super.getHeight() + FontRenderer.INSTANCE.getHeight()
                * (this.getLabel().split("\n").length - 1)
                + 1;
    }

    protected void renderButtonBackground(PoseStack poseStack) {
        Color buttonColor = this.getUiModule().buttonSetting.getValue();
        buttonColor = ColorUtils.withAlpha(buttonColor, buttonColor.getAlpha() / 255.0F * 0.1F);
        float left = this.panel.getX() + 1;
        float top = this.panel.getY() + this.yOffset + 0.5F;
        float right = this.panel.getX() + this.panel.getWidth() - 1;
        float bottom = this.panel.getY() + this.yOffset + this.getHeight() - 0.5F;
        if (this.getUiModule().elementGradientSetting.getValue()) {
            GuiCorners.fillGradient(poseStack, left, top, right, bottom, buttonColor.hashCode(),
                    ColorUtils.toArgb(buttonColor, 0), GuiCorners.Target.BUTTON);
        } else {
            GuiCorners.fill(poseStack, left, top, right, bottom,
                    this.getUiModule().buttonSetting.getValue().hashCode(), GuiCorners.Target.BUTTON);
        }
    }

    public String getLabel() {
        return this.labelSupplier.get();
    }

    public void setHoverOffsetEnabled(boolean enabled) {
        this.hoverOffsetEnabled = enabled;
    }
}