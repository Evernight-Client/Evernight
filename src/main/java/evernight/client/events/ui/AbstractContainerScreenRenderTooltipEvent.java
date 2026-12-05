package evernight.client.events.ui;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;

import java.util.List;
import evernight.client.events.core.CancellableEvent;

public final class AbstractContainerScreenRenderTooltipEvent extends CancellableEvent {
    public static int mouseX;
    public static int mouseY;
    private final Screen screen;
    private List<ClientTooltipComponent> tooltipComponents;
    private int x;
    private int y;

    public AbstractContainerScreenRenderTooltipEvent(Screen screen, List<ClientTooltipComponent> tooltipComponents, int x, int y, int currentMouseX, int currentMouseY) {
        this.screen = screen;
        this.tooltipComponents = tooltipComponents;
        this.x = x;
        this.y = y;
        mouseX = currentMouseX;
        mouseY = currentMouseY;
    }

    public Screen getScreen() {
        return this.screen;
    }

    public List<ClientTooltipComponent> getTooltipComponents() {
        return this.tooltipComponents;
    }

    public void setTooltipComponents(List<ClientTooltipComponent> tooltipComponents) {
        this.tooltipComponents = tooltipComponents;
    }

    public int getX() {
        return this.x;
    }

    public void setX(int x) {
        this.x = x;
    }

    public int getY() {
        return this.y;
    }

    public void setY(int y) {
        this.y = y;
    }
}
