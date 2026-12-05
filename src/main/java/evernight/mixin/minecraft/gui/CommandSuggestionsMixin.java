package evernight.mixin.minecraft.gui;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.suggestion.Suggestions;
import evernight.client.ClientAccess;
import evernight.client.managers.registry.CommandRegistry;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.components.CommandSuggestions.SuggestionsList;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.CompletableFuture;

@Mixin(CommandSuggestions.class)
public abstract class CommandSuggestionsMixin implements ClientAccess {
    @Shadow
    @Final
    EditBox input;
    @Shadow
    boolean keepSuggestions;
    @Shadow
    private ParseResults<ClientSuggestionProvider> currentParse;
    @Shadow
    private CompletableFuture<Suggestions> pendingSuggestions;
    @Shadow
    private SuggestionsList suggestions;

    @Shadow
    public abstract void showSuggestions(boolean narrate);

    @Inject(method = "updateCommandInfo", at = @At(value = "INVOKE", target = "Lcom/mojang/brigadier/StringReader;canRead()Z", remap = false), cancellable = true)
    public void updateClientCommandSuggestions(CallbackInfo callback, @Local StringReader reader) {
        String prefix = CommandRegistry.getPrefix();
        if (reader.canRead(prefix.length()) && reader.getString().startsWith(prefix, reader.getCursor())) {
            reader.setCursor(reader.getCursor() + prefix.length());
            // CommandRegistry is outside the mixin scope and types its dispatcher with SharedSuggestionProvider;
            // this client path always parses with the concrete ClientSuggestionProvider source.
            @SuppressWarnings("unchecked")
            CommandDispatcher<ClientSuggestionProvider> dispatcher = (CommandDispatcher<ClientSuggestionProvider>) (CommandDispatcher<?>) CommandRegistry.commandDispatcher;
            if (this.currentParse == null) {
                this.currentParse = dispatcher.parse(reader, (ClientSuggestionProvider) CommandRegistry.suggestionSource);
            }
            int cursor = this.input.getCursorPosition();
            if (cursor >= 1 && (this.suggestions == null || !this.keepSuggestions)) {
                this.pendingSuggestions = dispatcher.getCompletionSuggestions(this.currentParse, cursor);
                this.pendingSuggestions.thenRun(() -> {
                    if (this.pendingSuggestions.isDone()) {
                        this.showSuggestions(false);
                    }
                });
            }
            callback.cancel();
        }
    }
}
