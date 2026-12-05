package evernight.client.access;

import net.minecraft.client.GuiMessage.Line;

import java.util.List;

public interface VisibleChatLinesAccess {
    List<Line> getVisible();
}
