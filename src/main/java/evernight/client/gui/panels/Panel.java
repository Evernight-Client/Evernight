package evernight.client.gui.panels;

import com.mojang.blaze3d.vertex.PoseStack;
import evernight.client.ClientAccess;
import evernight.client.ClientContext;
import evernight.client.gui.core.GuiElement;
import evernight.client.gui.core.ScissorStack;
import evernight.client.gui.screens.core.ClientScreen;
import evernight.client.modules.client.UI.UIModule;
import evernight.client.render.*;
import evernight.client.render.text.Translations;
import evernight.client.settings.core.NamedEntry;
import evernight.client.utils.core.ClampedInterpolatedFloat;
import evernight.client.utils.core.FloatAnimation;
import evernight.client.utils.core.InterpolatedFloat;
import evernight.client.utils.inventory.RegistryContainer;
import net.minecraft.util.Mth;

import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import evernight.client.render.color.Catppuccin;
import evernight.client.render.color.ColorUtils;
import evernight.client.render.font.FontRenderer;
import evernight.client.render.gui.GuiDrawUtils;
import evernight.client.render.gui.GuiCorners;
import evernight.client.render.gui.GuiScaleUtils;

public class Panel implements RegistryContainer<GuiElement>, GuiElement, NamedEntry {
    private static final float SCROLL_RECOVERY_FPS_BASE = 200.0F;
    private static final float SCROLL_RECOVERY_SPEED = 20.0F;
    private static final int SLOW_FRAME_RATE = 40;
    private static final int MAX_SCROLL_OVERSHOOT = 40;
    public final ArrayList<GuiElement> children = new ArrayList<>();
    protected final ClampedInterpolatedFloat expansionAnimation = new ClampedInterpolatedFloat(() -> 2.0F,
            true);
    protected final int baseWidth;
    private final InterpolatedFloat scrollAnimation = new InterpolatedFloat(
            () -> this.getUiModule().animSpeedSetting.getValue() * 2.0F, true);
    private final FloatAnimation topScrollFadeAnimation = new FloatAnimation();
    private final FloatAnimation bottomScrollFadeAnimation = new FloatAnimation();
    private final FloatAnimation headerAlphaAnimation = new FloatAnimation();
    private final String name;
    private Supplier<String> titleSupplier;
    public int dragOffsetX;
    public int dragOffsetY;
    protected boolean expanded;
    protected int y;
    protected int x;
    protected boolean dragging;
    private int height;
    private int contentHeight;
    private boolean heightLimitDisabled;
    private int scrollOffset;
    private int scrollRecoveryCounter;

    public Panel(String name) {
        this.name = name;
        this.baseWidth = 92;
        this.dragOffsetX = 0;
        this.expanded = true;
        this.y = 5;
        this.x = 5;
        this.dragging = false;
        this.expansionAnimation.setValue(1.0F);
        this.headerAlphaAnimation.setValue(1.0F);
    }

    public Panel(String name, Supplier<String> titleSupplier) {
        this(name);
        this.titleSupplier = titleSupplier;
    }

    private static double getDragScale() {
        return GuiScaleUtils.getScaleMultiplier();
    }

    public void updateLayout() {
        int animatedScrollOffset = (int) this.scrollAnimation.getValue();
        int nextYOffset = this.getHeaderHeight() + 1 + animatedScrollOffset;
        for (GuiElement child : this.children) {
            if (!this.isChildVisible(child)) {
                child.setYOffset(0);
            } else {
                child.setYOffset(nextYOffset);
                nextYOffset += child.getHeight();
            }
        }
        int heightLimit = this.getHeightLimit();
        this.contentHeight = this.expansionAnimation.getValue() == 0.0F ? this.getHeaderHeight() + 1
                : nextYOffset - animatedScrollOffset;
        if (this.heightLimitDisabled) {
            this.height = this.contentHeight;
        } else {
            this.height = Math.min(this.contentHeight, heightLimit);
        }
    }

    private void recoverScrollOffset() {
        if (!this.heightLimitDisabled) {
            int minimumOffset = Math.min(-this.contentHeight + this.height, 0);
            byte maximumOffset = 0;
            int framesPerSecond = ClientContext.frameTiming.getFramesPerSecond();
            float recoveryDivisor = framesPerSecond / SCROLL_RECOVERY_FPS_BASE * SCROLL_RECOVERY_SPEED;
            if (framesPerSecond <= SLOW_FRAME_RATE) {
                recoveryDivisor /= 2.0F;
            }
            if (this.scrollOffset < minimumOffset) {
                this.scrollOffset = this.scrollOffset
                        + (int) Math.min(this.scrollRecoveryCounter++ / recoveryDivisor,
                        minimumOffset - this.scrollOffset);
            } else if (this.scrollOffset > maximumOffset) {
                this.scrollOffset = this.scrollOffset
                        - (int) Math.min(this.scrollRecoveryCounter++ / recoveryDivisor,
                        this.scrollOffset - maximumOffset);
            } else {
                this.scrollRecoveryCounter = 0;
            }
            this.scrollOffset = Mth.clamp(this.scrollOffset, minimumOffset - MAX_SCROLL_OVERSHOOT,
                    maximumOffset + MAX_SCROLL_OVERSHOOT);
        }
    }

    public void disableHeightLimit() {
        this.setHeightLimitDisabled(true);
    }

    /**
     * Enables or disables the panel's height limit. Disabling it renders the panel at its full content
     * height and stops the internal wheel scroll, which the tiling layout uses so the viewport pan can
     * reveal panels that extend past the screen edge. The scroll offset is reset when the limit is
     * disabled so leftover scrolling does not clip the top of the panel.
     */
    public void setHeightLimitDisabled(boolean disabled) {
        if (this.heightLimitDisabled == disabled) {
            return;
        }
        this.heightLimitDisabled = disabled;
        if (disabled) {
            this.scrollOffset = 0;
            this.scrollRecoveryCounter = 0;
            this.scrollAnimation.setValue(0.0F);
        }
    }

    protected int getHeightLimit() {
        float guiScale = 1.0F;
        if (ClientAccess.evernightMinecraft.screen instanceof ClientScreen clientScreen) {
            guiScale = clientScreen.getGuiScale();
        }
        return (int) ((GuiScaleUtils.getBaseScaledHeight() - 50) / guiScale);
    }

    @Override
    public int getHeight() {
        return this.height;
    }

    public ArrayList<GuiElement> getChildren() {
        return this.children;
    }

    public void setExpanded(boolean expanded) {
        this.expanded = expanded;
    }

    public int getWidth() {
        return this.baseWidth + (UIModule.INSTANCE.styleSetting.getValue()).getWidthPadding();
    }

    public boolean isDragging() {
        return this.dragging;
    }

    public void setDragging(boolean requestedDragging) {
        if (requestedDragging && !ClientContext.getClickGui().isPanelDragging()) {
            ClientContext.getClickGui().setPanelDragging(true);
            this.dragging = true;
        } else {
            if (ClientContext.getClickGui().isPanelDragging()) {
                ClientContext.getClickGui().setPanelDragging(false);
            }
            this.dragging = false;
        }
    }

    public void updateDragPosition(int mouseX, int mouseY) {
        if (this.dragging) {
            double guiScale = getDragScale();
            this.setX((int) Math.clamp(mouseX - this.dragOffsetX, 0.0,
                    ClientAccess.evernightMinecraft.getWindow().getGuiScaledWidth() / guiScale
                            - this.getWidth()));
            this.setY((int) Math.clamp(mouseY - this.dragOffsetY, 0.0,
                    ClientAccess.evernightMinecraft.getWindow().getGuiScaledHeight() / guiScale
                            - this.getHeight()));
        }
    }

    public float getExpansionValue() {
        return this.expansionAnimation.getValue();
    }

    @Override
    public void keyPressed(int keyCode) {
        if (this.expanded) {
            for (GuiElement child : this.children) {
                child.keyPressed(keyCode);
            }
        }
    }

    public int getHeaderHeight() {
        return this.getUiModule().styleSetting.getValue() == UIModule.StyleChoice.SLIM ? (int) (12L)
                : (int) (14L);
    }

    @Override
    public String getName() {
        return this.name;
    }

    /**
     * Header label shown by the panel. Resolved on every render so switching the language while the
     * screen is open updates already-constructed panels too.
     */
    public String getTitle() {
        return this.titleSupplier == null ? Translations.panel(this.name) : this.titleSupplier.get();
    }

    @Override
    public String getDisplayName() {
        return this.getTitle();
    }

    @Override
    public boolean register(GuiElement child) {
        return this.registerChild(child);
    }

    @Override
    public void init() {
        if (this.expanded) {
            for (GuiElement child : this.children) {
                child.init();
            }
        }
    }

    @Override
    public boolean unregister(GuiElement child) {
        return this.children.remove(child);
    }

    public int getY() {
        return this.y;
    }

    public void setY(int y) {
        this.y = y;
    }

    @Override
    public List<GuiElement> getRegistry() {
        return this.children;
    }

    public int getX() {
        return this.x;
    }

    public void setX(int x) {
        this.x = x;
    }

    private void renderScrollFade(PoseStack poseStack, float fadeAmount, boolean top) {
        float expansionValue = this.getExpansionValue();
        if (expansionValue < 1.0F) {
            fadeAmount *= expansionValue;
        }
        Color uiColor = UIModule.INSTANCE.colorSetting.getValue();
        int startColor = ColorUtils.toArgb(uiColor, 0);
        int endColor = ColorUtils.toArgb(uiColor, 0.3F * fadeAmount);
        if (top) {
            startColor = endColor;
            endColor = ColorUtils.toArgb(uiColor, 0);
        }
        if (fadeAmount != 0.0F) {
            // End the fade on the same pixel-snapped line the body background ends on, otherwise it
            // paints a last row of colour below the rounded bottom edge.
            float bodyBottom = this.y + (int) (this.height * expansionValue) + 0.5F;
            float fadeTop = top ? this.y + this.getHeaderHeight() : bodyBottom - 10.5F;
            // The bottom fade is clipped by the panel silhouette, otherwise its square corners paint
            // over the rounded bottom edge it is supposed to fade into.
            GuiCorners.fillGradient(poseStack, this.x, fadeTop, this.x + this.getWidth(), fadeTop + 10.5F,
                    startColor, endColor, false, !top);
        }
    }

    public void addChildren(GuiElement... children) {
        for (GuiElement child : children) {
            this.addChild(child);
        }
    }

    @Override
    public void render(PoseStack poseStack, double mouseX, double mouseY) {
        Color uiColor = this.getUiModule().colorSetting.getValue();
        this.expansionAnimation.setTarget(this.expanded ? 1.0F : 0.0F);
        float expansionValue = this.expansionAnimation.updateAndGet();
        this.scrollAnimation.setTarget(this.scrollOffset);
        this.scrollAnimation.updateAndGet();
        this.headerAlphaAnimation.setTarget(expansionValue
                > 0.25F || this.isMouseOverHeader(mouseX, mouseY), 200L);
        float headerVerticalOffset = this.getUiModule().lineSetting.getValue() ? 0.0F : 0.5F;
        boolean hasBody = expansionValue > 0.0F && !this.children.isEmpty();
        // Every part of the body (background, scissor and outline) follows the same pixel-snapped
        // animated height; a mismatch leaves the rounded bottom edge clipped or sticking out.
        float animatedHeight = (int) (this.height * expansionValue) + 0.5F;
        GuiCorners.fill(poseStack, this.x, this.y, this.x + this.getWidth(), this.y
                + this.getHeaderHeight() + headerVerticalOffset, this.applyHeaderAlpha(uiColor).hashCode(),
                true, !hasBody);
        FontRenderer.INSTANCE.drawWithShadow(poseStack, this.getTitle(), this.x + (2), this.y
                + this.getHeaderHeight() / 2.0F - FontRenderer.INSTANCE.getHeight() / 2.0F
                + headerVerticalOffset, this.applyHeaderAlpha(Catppuccin.TEXT));
        if (expansionValue != 0.0F) {
            GuiDrawUtils.flush();
            ScissorStack.push(this.x - 1, this.y + this.getHeaderHeight(), this.getWidth() + 1,
                    (int) (this.height * expansionValue) + 1 - this.getHeaderHeight());
        }
        Color backgroundColor = UIModule.INSTANCE.backgroundSetting.getValue();
        if (expansionValue > 0.0F && !this.children.isEmpty()) {
            GuiCorners.fill(poseStack, this.x, this.y + this.getHeaderHeight(), this.x
                    + this.getWidth(), this.y + Math.max(this.getHeaderHeight(), animatedHeight),
                    backgroundColor.hashCode(), false, true);
            this.children.forEach(child -> {
                        if (this.isChildVisible(child)) {
                            child.update(mouseX, mouseY);
                            int childYOffset = child.getYOffset();
                            if (childYOffset <= this.height
                                    && childYOffset + child.getHeight() >= 0) {
                                child.render(poseStack, mouseX, mouseY);
                            }
                        }
                    }
            );
        }
        if (expansionValue != 0.0F) {
            GuiDrawUtils.flush();
            ScissorStack.pop();
        }
        poseStack.pushPose();
        poseStack.translate(0.0F, 0.0F, 500.0F);
        this.bottomScrollFadeAnimation.setTarget(this.scrollOffset > Math.min(-this.contentHeight
                + this.height, 0), 200L);
        this.topScrollFadeAnimation.setTarget(this.scrollOffset < 0, 200L);
        this.renderScrollFade(poseStack, this.bottomScrollFadeAnimation.getValue(), false);
        this.renderScrollFade(poseStack, this.topScrollFadeAnimation.getValue(), true);
        if (UIModule.INSTANCE.lineSetting.getValue()) {
            float outlineHeight = animatedHeight;
            if (outlineHeight <= this.getHeaderHeight() + (2)) {
                outlineHeight = this.getHeaderHeight();
            }
            GuiCorners.outline(poseStack, this.x, this.y, this.x
                    + this.getWidth(), this.y + outlineHeight, this.applyHeaderAlpha(uiColor));
        }
        poseStack.popPose();
        this.recoverScrollOffset();
        this.updateLayout();
        GuiDrawUtils.flush();
    }

    protected boolean isChildVisible(GuiElement child) {
        return true;
    }

    public void addChild(GuiElement child) {
        this.children.add(child);
    }

    public boolean isFullyExpanded() {
        return this.expanded && this.expansionAnimation.currentValue >= 1.0F;
    }

    @Override
    public boolean isMouseOver(double mouseX, double mouseY) {
        return mouseX >= this.x && mouseX <= this.x + this.getWidth() && mouseY >= this.y && mouseY <= this.y
                + this.height;
    }

    @Override
    public void mouseClicked(double mouseX, double mouseY, int button) {
        if (this.isMouseOverHeader(mouseX, mouseY) && button == 1) {
            this.setExpanded(!this.expanded);
        }
        if (this.expanded) {
            for (GuiElement child : this.children) {
                child.mouseClicked(mouseX, mouseY, button);
            }
        }
    }

    public boolean registerChild(GuiElement child) {
        return this.getRegistry().add(child);
    }

    @Override
    public void mouseReleased(double mouseX, double mouseY, int button) {
        if (this.expanded) {
            for (GuiElement child : this.children) {
                child.mouseReleased(mouseX, mouseY, button);
            }
        }
    }

    @Override
    public void mouseScrolled(double mouseX, double mouseY, double scrollAmount) {
        if (this.expanded) {
            if (this.isMouseOver(mouseX, mouseY) && !this.heightLimitDisabled) {
                this.scrollOffset = this.scrollOffset + (int) (scrollAmount * 20.0D);
            }
            for (GuiElement child : this.children) {
                child.mouseScrolled(mouseX, mouseY, scrollAmount);
            }
        }
    }

    @Override
    public void charTyped(char character) {
        if (this.expanded) {
            for (GuiElement child : this.children) {
                child.charTyped(character);
            }
        }
    }

    protected Color applyHeaderAlpha(Color color) {
        float alphaFactor = this.headerAlphaAnimation.getValue() * 0.5F + 0.5F;
        return ColorUtils.withAlpha(color, color.getAlpha() / 255.0F * alphaFactor);
    }

    public boolean isMouseOverHeader(double mouseX, double mouseY) {
        return mouseX >= this.x && mouseX <= this.x + this.getWidth() && mouseY >= this.y && mouseY <= this.y
                + this.getHeaderHeight();
    }
}