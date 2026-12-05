package evernight.client.managers.command;

import com.mojang.brigadier.RedirectModifier;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import net.minecraft.commands.SharedSuggestionProvider;

import java.util.Iterator;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

public final class CommandAliasBuilder extends LiteralArgumentBuilder<SharedSuggestionProvider> {
    public CommandAliasBuilder(String literal) {
        super(literal);
    }

    @Override
    public LiteralCommandNode<SharedSuggestionProvider> build() {
        CommandAliasBuilder.CommandAliasNode node = new CommandAliasBuilder.CommandAliasNode(
                getLiteral(), getCommand(), getRequirement(), getRedirect(), getRedirectModifier(), isFork());
        Iterator<CommandNode<SharedSuggestionProvider>> children = this.getArguments().iterator();
        while (children.hasNext()) {
            CommandNode<SharedSuggestionProvider> child = children.next();
            node.addChild(child);
        }
        return node;
    }

    public static class CommandAliasNode extends LiteralCommandNode<SharedSuggestionProvider> {
        public CommandAliasNode(String literal, com.mojang.brigadier.Command<SharedSuggestionProvider> command,
                Predicate<SharedSuggestionProvider> requirement, CommandNode<SharedSuggestionProvider> redirect,
                RedirectModifier<SharedSuggestionProvider> redirectModifier, boolean forks) {
            super(literal, command, requirement, redirect, redirectModifier, forks);
        }

        @Override
        public CompletableFuture<Suggestions> listSuggestions(CommandContext<SharedSuggestionProvider> context, SuggestionsBuilder builder) {
            String literalName = this.getName();
            String remaining = builder.getRemainingLowerCase();
            if (literalName.startsWith(remaining)) {
                String remainingForLength = builder.getRemainingLowerCase();
                int typedLength = remainingForLength.length();
                if (typedLength > 3) {
                    String literalToSuggest = this.getName();
                    SuggestionsBuilder resultBuilder = builder.suggest(literalToSuggest);
                    return resultBuilder.buildFuture();
                }
            }
            return Suggestions.empty();
        }
    }
}
