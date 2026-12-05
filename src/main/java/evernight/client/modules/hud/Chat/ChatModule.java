package evernight.client.modules.hud.Chat;

import com.mojang.blaze3d.platform.Window;
import evernight.client.ClientAccess;
import evernight.client.modules.HudWidgetModule;
import evernight.client.render.hud.ResizableHudWidgetRenderer;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.ChatComponent;

public class ChatModule extends HudWidgetModule {
    public ChatModule() {
        super("Chat");
        ResizableHudWidgetRenderer renderer = new ResizableHudWidgetRenderer(this);
        this.setRenderer(renderer);
    }

    public float getChatOffsetY() {
        if (this.renderer.getDimensions() == null) {
            return 0.0F;
        }
        Window window = ClientAccess.evernightMinecraft.getWindow();
        float screenHeight = window.getGuiScaledHeight();
        float scale = this.getChatScale();
        float baselineY = screenHeight - 40.0F;
        float unscaledOffsetY = (this.renderer.getY() - baselineY) / scale;
        return unscaledOffsetY + this.getUnfocusedChatHeight();
    }

    private float getChatScale() {
        Options options = ClientAccess.evernightMinecraft.options;
        OptionInstance<Double> chatScale = options.chatScale();
        Double scale = chatScale.get();
        return scale.floatValue();
    }

    public float getChatOffsetX() {
        if (this.renderer.getDimensions() == null) {
            return 0.0F;
        }
        float scale = this.getChatScale();
        return this.renderer.getX() / scale;
    }

    @Override
    public float[] calculateDimensions() {
        float[] dimensions = new float[2];
        Options options = ClientAccess.evernightMinecraft.options;
        OptionInstance<Double> chatWidth = options.chatWidth();
        Double widthOption = chatWidth.get();
        float sizeValue = widthOption.floatValue();
        sizeValue *= 280.0F;
        sizeValue += 40.0F;
        float scalePadding = 12.0F;
        dimensions[0] = sizeValue + scalePadding * this.getChatScale();
        sizeValue = this.getUnfocusedChatHeight();
        dimensions[1] = sizeValue * this.getChatScale();
        return dimensions;
    }

    private float getUnfocusedChatHeight() {
        Options options = ClientAccess.evernightMinecraft.options;
        OptionInstance<Double> unfocusedHeight = options.chatHeightUnfocused();
        Double heightOption = unfocusedHeight.get();
        double roundedHeight = heightOption.floatValue();
        return ChatComponent.getHeight(roundedHeight);
    }
}