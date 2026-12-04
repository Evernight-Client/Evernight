package evernight.client.gui.components.base;

import com.mojang.blaze3d.vertex.PoseStack;
import evernight.client.gui.panels.Panel;
import evernight.client.render.gui.GuiCorners;

import java.util.function.Supplier;

public class ActionButtonComponent extends ButtonComponent {
    private final Runnable action;

    public ActionButtonComponent(Panel parentPanel, String label, Runnable action) {
        this(parentPanel, () -> label, action, true);
    }

    public ActionButtonComponent(Panel parentPanel, Supplier<String> labelSupplier, Runnable action) {
        this(parentPanel, labelSupplier, action, true);
    }

    /**
     * @param translateLabel {@code false} when the label is already-localised text or user data (a
     *                       trade/preset name, a registry entry, ...) instead of an
     *                       {@code evernight.ui.*} key
     */
    public ActionButtonComponent(Panel parentPanel, String label, Runnable action, boolean translateLabel) {
        this(parentPanel, () -> label, action, translateLabel);
    }

    public ActionButtonComponent(Panel parentPanel, Supplier<String> labelSupplier, Runnable action,
                                 boolean translateLabel) {
        super(parentPanel, labelSupplier, translateLabel);
        this.action = action;
        this.setHoverOffsetEnabled(true);
    }

    @Override
    public void render(PoseStack poseStack, double mouseX, double mouseY) {
        if (this.isHighlighted()) {
            GuiCorners.fill(poseStack, this.panel.getX() + 1, this.panel.getY() + this.yOffset
                    + 0.5F, this.panel.getX() + this.panel.getWidth() - 1, this.panel.getY() + this.yOffset
                    + this.getHeight() - 0.5F, this.getUiModule().colorSetting.getValue().hashCode(),
                    GuiCorners.Target.BUTTON);
        }
        super.render(poseStack, mouseX, mouseY);
    }

    @Override
    public void mouseClicked(double mouseX, double mouseY, int button) {
        super.mouseClicked(mouseX, mouseY, button);
        if (this.isMouseOver(mouseX, mouseY) && button == 0) {
            this.action.run();
        }
    }

    public boolean isHighlighted() {
        return true;
    }
}