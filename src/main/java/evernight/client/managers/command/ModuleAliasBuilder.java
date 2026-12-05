package evernight.client.managers.command;

import com.mojang.brigadier.RedirectModifier;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import evernight.client.ClientContext;
import evernight.client.commands.Command;
import net.minecraft.commands.SharedSuggestionProvider;

import java.util.Iterator;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import evernight.client.managers.registry.CommandRegistry;

public class ModuleAliasBuilder extends LiteralArgumentBuilder<SharedSuggestionProvider> {
    public ModuleAliasBuilder(String literal) {
        super(literal);
    }

    @Override
    public LiteralCommandNode<SharedSuggestionProvider> build() {
        ModuleAliasBuilder.ModuleAliasNode node = new ModuleAliasBuilder.ModuleAliasNode(
                getLiteral(), getCommand(), getRequirement(), getRedirect(), getRedirectModifier(), isFork());
        Iterator<CommandNode<SharedSuggestionProvider>> children = this.getArguments().iterator();
        while (children.hasNext()) {
            CommandNode<SharedSuggestionProvider> child = children.next();
            node.addChild(child);
        }
        return node;
    }

    public static class ModuleAliasNode extends LiteralCommandNode<SharedSuggestionProvider> {
        public ModuleAliasNode(String literal, com.mojang.brigadier.Command<SharedSuggestionProvider> command,
                Predicate<SharedSuggestionProvider> requirement, CommandNode<SharedSuggestionProvider> redirect,
                RedirectModifier<SharedSuggestionProvider> redirectModifier, boolean forks) {
            super(literal, command, requirement, redirect, redirectModifier, forks);
        }

        @Override
        public CompletableFuture<Suggestions> listSuggestions(CommandContext<SharedSuggestionProvider> context, SuggestionsBuilder builder) {
            CommandRegistry registry = ClientContext.commandRegistry;
            Iterator<Command> commands = registry.getRegistry().iterator();
            while (commands.hasNext()) {
                Command command = commands.next();
                String commandName = command.getName();
                String remaining = builder.getRemainingLowerCase();
                if (commandName.startsWith(remaining)) {
                    return Suggestions.empty();
                }
            }
            return super.listSuggestions(context, builder);
        }
    }
}
