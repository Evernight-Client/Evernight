package evernight.client.commands.movement.Angle;

import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import evernight.client.ClientContext;
import evernight.client.managers.player.RotationManager;
import evernight.client.modules.player.RotationLock.RotationLockModule;
import evernight.client.render.text.Translations;
import evernight.client.utils.chat.ChatUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import evernight.client.commands.arguments.PositionArgument;
import evernight.client.commands.Command;
import net.minecraft.commands.SharedSuggestionProvider;

public final class AngleCommand extends Command {
    private static final RotationLockModule rotationLock;

    static {
        rotationLock = ClientContext.getModule(RotationLockModule.class);
    }

    public AngleCommand() {
        super("angle");
    }

    @Override
    public void exec(LiteralArgumentBuilder<SharedSuggestionProvider> builder) {
        String positionArgumentName = "pos";
        PositionArgument positionArgument = new PositionArgument();
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> positionBuilder = Command.argument(positionArgumentName, positionArgument);
        LiteralArgumentBuilder<SharedSuggestionProvider> yawLockBuilder = Command.literal("yawlock");
        com.mojang.brigadier.Command<SharedSuggestionProvider> yawLockAction = commandContext -> {
            Vec3 position = commandContext.getArgument("pos", Vec3.class);
            float[] rotations = RotationManager.getRotationsToPosition(position);
            rotationLock.yawValueSetting.setValue(rotations[0]);
            return 1;
        };
        ArgumentBuilder<SharedSuggestionProvider, ?> yawLock = yawLockBuilder.executes(yawLockAction);
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> positionWithYawLock = positionBuilder.then(yawLock);
        com.mojang.brigadier.Command<SharedSuggestionProvider> angleAction = commandContext -> {
            Vec3 position = commandContext.getArgument("pos", Vec3.class);
            float[] rotations = RotationManager.getRotationsToPosition(position);
            String messageText = Translations.format("commands.Angle.Calculated", rotations[0], rotations[1]);
            Component message = Component.literal(messageText);
            ChatUtils.printChat(message, -1);
            return 1;
        };
        ArgumentBuilder<SharedSuggestionProvider, ?> angle = positionWithYawLock.executes(angleAction);
        builder.then(angle);
    }
}