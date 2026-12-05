package evernight.client.commands.control.Glint;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import evernight.client.ClientContext;
import evernight.client.managers.registry.GlintRegistry;
import evernight.client.render.text.Translations;
import evernight.client.settings.types.RegistrySetSetting;
import evernight.client.utils.chat.ChatUtils;
import net.minecraft.core.DefaultedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import evernight.client.commands.arguments.EnumArgumentType;
import evernight.client.commands.arguments.RegistryEntryArgument;
import evernight.client.commands.Command;
import net.minecraft.commands.SharedSuggestionProvider;

public final class GlintCommand extends Command {
    public GlintCommand() {
        super("glint");
    }

    @Override
    public void exec(LiteralArgumentBuilder<SharedSuggestionProvider> commandBuilder) {
        EnumArgumentType<GlintRegistry.GlintMode> glintType = new EnumArgumentType<>(GlintRegistry.GlintMode.class, "Glint");
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> glintArgument = Command.argument("glint", glintType);
        LiteralArgumentBuilder<SharedSuggestionProvider> clearBuilder = Command.literal("clear");
        com.mojang.brigadier.Command<SharedSuggestionProvider> clearExecutor = this::clearGlintItems;
        ArgumentBuilder<SharedSuggestionProvider, ?> clearBranch = clearBuilder.executes(clearExecutor);
        glintArgument = glintArgument.then(clearBranch);
        DefaultedRegistry<Item> itemRegistry = BuiltInRegistries.ITEM;
        ArgumentType<?> itemType = RegistryEntryArgument.registry(itemRegistry);
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> itemBuilder = Command.argument("item", itemType);
        com.mojang.brigadier.Command<SharedSuggestionProvider> itemExecutor = this::setItemGlint;
        ArgumentBuilder<SharedSuggestionProvider, ?> itemBranch = itemBuilder.executes(itemExecutor);
        ArgumentBuilder<SharedSuggestionProvider, ?> completedGlintArgument = glintArgument.then(itemBranch);
        commandBuilder.then(completedGlintArgument);
    }

    private int setItemGlint(CommandContext<SharedSuggestionProvider> commandContext) {
        GlintRegistry.GlintMode glintMode = commandContext.getArgument("glint", GlintRegistry.GlintMode.class);
        Item selectedItem = commandContext.getArgument("item", Item.class);
        String itemName = selectedItem.getDefaultInstance().getHoverName().getString();
        GlintRegistry glintManager = ClientContext.glintRegistry;
        boolean added = glintManager.toggle(selectedItem, glintMode);
        ChatUtils.printChat(Component.literal(Translations.ui(added ? "commands.Glint.AddedPrefix" : "commands.Glint.RemovedPrefix")).append(this.formatText(itemName)).append(Translations.ui(added ? "commands.Glint.AddedMiddle" : "commands.Glint.RemovedMiddle")).append(this.formatText(glintMode.getName())).append(Translations.ui("commands.Glint.Suffix")), ChatUtils.DEFAULT_SIGNATURE);
        return 1;
    }

    private int clearGlintItems(CommandContext<SharedSuggestionProvider> commandContext) {
        GlintRegistry.GlintMode capturedGlintMode = commandContext.getArgument("glint", GlintRegistry.GlintMode.class);
        GlintRegistry glintManager = ClientContext.glintRegistry;
        RegistrySetSetting<?> configuredItems = glintManager.getItems(capturedGlintMode);
        configuredItems.getValue().clear();
        ChatUtils.printChat(Component.literal(Translations.ui("commands.Glint.ClearedPrefix")).append(this.formatText(capturedGlintMode.getName())).append(Translations.ui("commands.Glint.ClearedSuffix")), ChatUtils.DEFAULT_SIGNATURE);
        return 1;
    }
}