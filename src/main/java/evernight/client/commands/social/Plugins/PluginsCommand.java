package evernight.client.commands.social.Plugins;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import evernight.client.ClientAccess;
import evernight.client.events.core.EventHandler;
import evernight.client.events.network.PacketEvent;
import evernight.client.events.bus.EventBus;
import evernight.client.render.color.ColorUtils;
import evernight.client.render.text.Translations;
import evernight.client.utils.core.ElapsedTimer;
import evernight.client.utils.chat.ChatUtils;
import evernight.client.utils.network.PacketSender;
import net.minecraft.ChatFormatting;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundCommandSuggestionsPacket;
import net.minecraft.network.protocol.game.ServerboundCommandSuggestionPacket;

import java.util.HashSet;
import java.util.List;
import evernight.client.commands.Command;
import net.minecraft.commands.SharedSuggestionProvider;

public final class PluginsCommand extends Command {
    private final ElapsedTimer stopwatch = new ElapsedTimer();
    private boolean queryPending;

    public PluginsCommand() {
        super("plugins");
        PluginsCommand command = this;
        EventBus eventBus = ClientAccess.eventBus;
        eventBus.subscribe(command);
    }

    @Override
    public void exec(LiteralArgumentBuilder<SharedSuggestionProvider> root) {
        com.mojang.brigadier.Command<SharedSuggestionProvider> fetchAction = context -> {
            PacketSender.send(new ServerboundCommandSuggestionPacket(0, "/"));
            MutableComponent fetchingMessage = Component.literal(Translations.ui("commands.Plugins.Fetching"));
            ChatUtils.printChat(fetchingMessage, ChatUtils.createSignature(-3));
            this.stopwatch.reset();
            this.queryPending = true;
            return 1;
        };
        root.executes(fetchAction);
    }

    private Component formatPlugins(Iterable<String> commandNames) {
        HashSet<String> namespaces = new HashSet<>();
        for (String commandName : commandNames) {
            String[] parts = commandName.split(":");
            if (parts.length > 1 && !parts[0].isEmpty()) {
                namespaces.add(parts[0]);
            }
        }
        Component pluginList = ComponentUtils.formatList(namespaces, pluginName ->
                Component.literal(pluginName).withStyle(style ->
                        ChatUtils.withDynamicColor(style, () -> ColorUtils.getThemeColor().hashCode())));
        MutableComponent message = Component.empty().append(Translations.ui("commands.Plugins.FoundPrefix"));
        Component count = Component.literal(String.valueOf(namespaces.size())).withStyle(ChatFormatting.GRAY);
        message = message.append(count);
        return message.append(Translations.ui("commands.Plugins.FoundSuffix")).append(pluginList);
    }

    @EventHandler
    private void onPacketReceive(PacketEvent.Receive event) {
        if (this.queryPending) {
            ElapsedTimer capturedTimer = this.stopwatch;
            if (capturedTimer.hasElapsed(3000L)) {
                this.queryPending = false;
                ClientPacketListener connection = ClientAccess.evernightMinecraft.player.connection;
                var dispatcher = connection.getCommands();
                var commandRoot = dispatcher.getRoot();
                List<String> commandNames = commandRoot.getChildren().stream().map(commandNode -> commandNode.getName())
                        .filter(commandName -> !commandName.contains("fabric-command-api-v2"))
                        .toList();
                if (commandNames.isEmpty()) {
                    MutableComponent failureMessage = Component.literal(Translations.ui("commands.Plugins.Failed"));
                    ChatUtils.printChat(failureMessage, ChatUtils.createSignature(-3));
                } else {
                    Component fallbackMessage = this.formatPlugins(commandNames);
                    ChatUtils.printChat(fallbackMessage, ChatUtils.createSignature(-3));
                }
            }
            if (event.getPacket() instanceof ClientboundCommandSuggestionsPacket suggestionsPacket) {
                this.queryPending = false;
                Suggestions suggestions = suggestionsPacket.toSuggestions();
                List<String> suggestionTexts = suggestions.getList().stream().map(Suggestion::getText).toList();
                Component suggestionMessage = this.formatPlugins(suggestionTexts);
                ChatUtils.printChat(suggestionMessage, ChatUtils.createSignature(-3));
            }
        }
    }
}