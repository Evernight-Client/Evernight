package evernight.client.access;

import evernight.client.ClientAccess;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.tooltip.TooltipComponent;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class TooltipComponentCapture implements ClientAccess {
    private static boolean captureEnabled;
    private static List<ClientTooltipComponent> capturedComponents;

    static {
        captureEnabled = false;
    }

    private TooltipComponentCapture() {
        throw new AssertionError();
    }

    public static List<ClientTooltipComponent> captureComponents(
            GuiGraphics graphics, List<Component> text, Optional<TooltipComponent> tooltipComponent) {
        captureEnabled = true;
        Font font = ClientAccess.evernightMinecraft.font;
        graphics.setTooltipForNextFrame(font, text, tooltipComponent, 0, 0);
        captureEnabled = false;
        if (capturedComponents == null) {
            return new ArrayList<ClientTooltipComponent>();
        }
        return new ArrayList<>(capturedComponents);
    }

    public static boolean isCaptureEnabled() {
        return captureEnabled;
    }

    public static void setCapturedComponents(List<ClientTooltipComponent> components) {
        capturedComponents = components;
    }
}
