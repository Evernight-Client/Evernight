package evernight.client.commands.movement.Clip;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import evernight.client.ClientAccess;
import evernight.client.render.text.Translations;
import evernight.client.utils.chat.ChatUtils;
import evernight.client.utils.math.MathConstants;
import evernight.client.utils.network.PacketSender;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.StatusOnly;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.world.entity.Entity;
import evernight.client.commands.Command;
import net.minecraft.commands.SharedSuggestionProvider;

public final class ClipCommand extends Command {
    public ClipCommand() {
        super("clip");
    }

    @Override
    public void exec(LiteralArgumentBuilder<SharedSuggestionProvider> builder) {
        LiteralArgumentBuilder<SharedSuggestionProvider> verticalCommand = Command.literal("v");
        ArgumentType<?> verticalType = FloatArgumentType.floatArg();
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> verticalValue = Command.argument("value", verticalType);
        com.mojang.brigadier.Command<SharedSuggestionProvider> verticalAction = context -> {
            Float argument = context.getArgument("value", Float.class);
            float requestedDistance = argument;
            float minimumDistance = -1e+04F;
            float maximumDistance = 1e+04F;
            float distance = Math.clamp(requestedDistance, minimumDistance, maximumDistance);
            sendAdditionalMovementPackets(distance, false);
            ChatUtils.printChat(Component.literal(Translations.ui("commands.Clip.VerticalPrefix")).append(this.formatText("%.1f".formatted(distance))).append(Translations.ui("commands.Clip.VerticalSuffix")), ChatUtils.DEFAULT_SIGNATURE);
            LocalPlayer playerForPassengerCheck = ClientAccess.evernightMinecraft.player;
            if (playerForPassengerCheck.isPassenger()) {
                LocalPlayer playerForVehicle = ClientAccess.evernightMinecraft.player;
                Entity vehicle = playerForVehicle.getVehicle();
                double x = ClientAccess.evernightMinecraft.player.getVehicle().getX();
                double y = ClientAccess.evernightMinecraft.player.getVehicle().getY() + distance;
                double z = ClientAccess.evernightMinecraft.player.getVehicle().getZ();
                vehicle.setPos(x, y, z);
            } else {
                LocalPlayer player = ClientAccess.evernightMinecraft.player;
                double x = player.getX();
                double y = ClientAccess.evernightMinecraft.player.getY() + distance;
                double z = ClientAccess.evernightMinecraft.player.getZ();
                player.setPos(x, y, z);
                double packetX = ClientAccess.evernightMinecraft.player.getX();
                double packetY = ClientAccess.evernightMinecraft.player.getY();
                double packetZ = ClientAccess.evernightMinecraft.player.getZ();
                PacketSender.sendPosition(packetX, packetY, packetZ, true);
            }
            return 1;
        };
        ArgumentBuilder<SharedSuggestionProvider, ?> verticalArguments = verticalValue.executes(verticalAction);
        ArgumentBuilder<SharedSuggestionProvider, ?> verticalSubcommand = verticalCommand.then(verticalArguments);
        LiteralArgumentBuilder<SharedSuggestionProvider> parent = builder.then(verticalSubcommand);
        LiteralArgumentBuilder<SharedSuggestionProvider> horizontalCommand = Command.literal("h");
        ArgumentType<?> horizontalType = FloatArgumentType.floatArg();
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> horizontalValue = Command.argument("value", horizontalType);
        com.mojang.brigadier.Command<SharedSuggestionProvider> horizontalAction = context -> {
            Float argument = context.getArgument("value", Float.class);
            float requestedDistance = argument;
            float minimumDistance = -3e+07F;
            float maximumDistance = 3e+07F;
            float distance = Math.clamp(requestedDistance, minimumDistance, maximumDistance);
            LocalPlayer playerForCosine = ClientAccess.evernightMinecraft.player;
            double cosineYaw = playerForCosine.getYRot() + MathConstants.NINETY_DEGREES;
            double cosine = Math.cos(Math.toRadians(cosineYaw));
            double sineYaw = ClientAccess.evernightMinecraft.player.getYRot() + MathConstants.NINETY_DEGREES;
            double sine = Math.sin(Math.toRadians(sineYaw));
            sendAdditionalMovementPackets(distance, true);
            ChatUtils.printChat(Component.literal(Translations.ui("commands.Clip.HorizontalPrefix")).append(this.formatText("%.1f".formatted(distance))).append(Translations.ui("commands.Clip.HorizontalSuffix")), ChatUtils.DEFAULT_SIGNATURE);
            if (ClientAccess.evernightMinecraft.player.isPassenger()) {
                LocalPlayer playerForVehicle = ClientAccess.evernightMinecraft.player;
                Entity vehicle = playerForVehicle.getVehicle();
                double x = ClientAccess.evernightMinecraft.player.getVehicle().getX() + distance * cosine;
                double y = ClientAccess.evernightMinecraft.player.getVehicle().getY();
                double z = ClientAccess.evernightMinecraft.player.getVehicle().getZ() + distance * sine;
                vehicle.setPos(x, y, z);
            } else {
                LocalPlayer player = ClientAccess.evernightMinecraft.player;
                double x = player.getX() + distance * cosine;
                double y = ClientAccess.evernightMinecraft.player.getY();
                double z = ClientAccess.evernightMinecraft.player.getZ() + distance * sine;
                player.setPos(x, y, z);
                double packetX = ClientAccess.evernightMinecraft.player.getX();
                double packetY = ClientAccess.evernightMinecraft.player.getY();
                double packetZ = ClientAccess.evernightMinecraft.player.getZ();
                PacketSender.sendPosition(packetX, packetY, packetZ, true);
            }
            return 1;
        };
        ArgumentBuilder<SharedSuggestionProvider, ?> horizontalArguments = horizontalValue.executes(horizontalAction);
        ArgumentBuilder<SharedSuggestionProvider, ?> horizontalSubcommand = horizontalCommand.then(horizontalArguments);
        parent.then(horizontalSubcommand);
    }

    private void sendAdditionalMovementPackets(float distance, boolean horizontal) {
        float step;
        if (horizontal) {
            step = 9.0F;
        } else {
            step = 1e+01F;
        }
        float steps = distance / step;
        int packetCount = (int) Math.ceil(Math.abs(steps));
        if (packetCount > (20)) {
            packetCount = 1;
        }
        for (int packetIndex = 0; packetIndex < packetCount - 1; packetIndex++) {
            LocalPlayer playerForPassengerCheck = ClientAccess.evernightMinecraft.player;
            if (playerForPassengerCheck.isPassenger()) {
                LocalPlayer playerForVehicle = ClientAccess.evernightMinecraft.player;
                Entity vehicle = playerForVehicle.getVehicle();
                Packet<?> packet = ServerboundMoveVehiclePacket.fromEntity(vehicle);
                PacketSender.send(packet);
            } else {
                Packet<?> packet = new StatusOnly(true, ClientAccess.evernightMinecraft.player.horizontalCollision);
                PacketSender.send(packet);
            }
        }
    }
}