package evernight.client.commands.player.Inventory;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import evernight.client.ClientAccess;
import evernight.client.render.text.Translations;
import evernight.client.settings.core.NamedEntry;
import evernight.client.utils.chat.ChatUtils;
import evernight.client.utils.inventory.InventoryUtils;
import net.minecraft.ReportedException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import net.minecraft.world.inventory.ClickType;
import evernight.client.commands.arguments.EnumArgumentType;
import evernight.client.commands.Command;
import net.minecraft.commands.SharedSuggestionProvider;

public class InventoryCommand extends Command {
    public InventoryCommand() {
        super("inventory");
    }

    private int openInventory(CommandContext<SharedSuggestionProvider> context) {
        MultiPlayerGameMode gameMode = ClientAccess.evernightMinecraft.gameMode;
        if (gameMode.isServerControlledInventory()) {
            LocalPlayer player = ClientAccess.evernightMinecraft.player;
            player.sendOpenInventory();
            return 1;
        } else {
            InventoryScreen inventoryScreen = new InventoryScreen(ClientAccess.evernightMinecraft.player);
            this.scheduleScreenChange(inventoryScreen);
            return 1;
        }
    }

    @Override
    public void exec(LiteralArgumentBuilder<SharedSuggestionProvider> root) {
        LiteralArgumentBuilder<SharedSuggestionProvider> openBuilder = Command.literal("open");
        com.mojang.brigadier.Command<SharedSuggestionProvider> openExecutor = this::openInventory;
        ArgumentBuilder<SharedSuggestionProvider, ?> openAction = openBuilder.executes(openExecutor);
        root.then(openAction);
        LiteralArgumentBuilder<SharedSuggestionProvider> closeBuilder = Command.literal("close");
        com.mojang.brigadier.Command<SharedSuggestionProvider> closeExecutor = this::closeInventory;
        ArgumentBuilder<SharedSuggestionProvider, ?> closeAction = closeBuilder.executes(closeExecutor);
        root.then(closeAction);
        LiteralArgumentBuilder<SharedSuggestionProvider> clickBuilder = Command.literal("click");
        IntegerArgumentType slotType = IntegerArgumentType.integer();
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> slotBuilder = Command.argument("slot", slotType);
        IntegerArgumentType buttonType = IntegerArgumentType.integer(0);
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> buttonBuilder = Command.argument("button", buttonType);
        EnumArgumentType<InventoryCommand.ClickAction> clickTypeArgument = new EnumArgumentType<>(InventoryCommand.ClickAction.class);
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> typeBuilder = Command.argument("type", clickTypeArgument);
        com.mojang.brigadier.Command<SharedSuggestionProvider> clickExecutor = this::clickInventory;
        ArgumentBuilder<SharedSuggestionProvider, ?> typeAction = typeBuilder.executes(clickExecutor);
        ArgumentBuilder<SharedSuggestionProvider, ?> buttonWithType = buttonBuilder.then(typeAction);
        ArgumentBuilder<SharedSuggestionProvider, ?> slotWithButton = slotBuilder.then(buttonWithType);
        ArgumentBuilder<SharedSuggestionProvider, ?> clickWithSlot = clickBuilder.then(slotWithButton);
        root.then(clickWithSlot);
    }

    private int clickInventory(CommandContext<SharedSuggestionProvider> context) {
        int slot = context.getArgument("slot", Integer.class);
        int button = context.getArgument("button", Integer.class);
        InventoryCommand.ClickAction clickAction = context.getArgument("type", InventoryCommand.ClickAction.class);
        ClickType clickType = clickAction.getClickType();
        try {
            InventoryUtils.clickSlot(slot, button, clickType);
        } catch (Throwable failure) {
            StringBuilder message = new StringBuilder();
            message.append(Translations.ui("commands.Inventory.ClickFailedPrefix"));
            if (failure instanceof ReportedException) {
                Throwable cause = failure.getCause();
                String causeMessage = cause.getMessage();
                message.append(causeMessage);
            } else {
                String failureMessage = failure.getMessage();
                message.append(failureMessage);
            }
            String text = message.toString();
            Component failureMessage = Component.nullToEmpty(text);
            MessageSignature failureSignature = ChatUtils.DEFAULT_SIGNATURE;
            ChatUtils.MessagePriority failurePriority = ChatUtils.MessagePriority.HIGH;
            ChatUtils.printChat(failureMessage, failureSignature, failurePriority);
        }
        return 1;
    }

    private int closeInventory(CommandContext<SharedSuggestionProvider> context) {
        Minecraft minecraft = ClientAccess.evernightMinecraft;
        minecraft.setScreen(null);
        return 1;
    }

    public enum ClickAction implements NamedEntry {
        PICKUP(ClickType.PICKUP, "pickup"),
        QUICK_MOVE(ClickType.QUICK_MOVE, "quick_move"),
        SWAP(ClickType.SWAP, "swap"),
        CLONE(ClickType.CLONE, "clone"),
        THROW(ClickType.THROW, "throw"),
        QUICK_CRAFT(ClickType.QUICK_CRAFT, "quick_craft"),
        PICKUP_ALL(ClickType.PICKUP_ALL, "pickup_all");
        private final ClickType clickType;
        private final String argumentName;

        ClickAction(ClickType clickType, String argumentName) {
            this.clickType = clickType;
            this.argumentName = argumentName;
        }

        public ClickType getClickType() {
            return this.clickType;
        }

        @Override
        public String getName() {
            return this.argumentName;
        }
    }
}