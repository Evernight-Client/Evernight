package evernight.client.commands.control.Macro;

import com.google.gson.*;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.context.StringRange;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import evernight.client.ClientAccess;
import evernight.client.ClientContext;
import evernight.client.config.json.JsonUtils;
import evernight.client.events.core.EventHandler;
import evernight.client.events.input.InputPressEvent;
import evernight.client.managers.registry.CommandRegistry;
import evernight.client.managers.registry.MacroRegistry;
import evernight.client.modules.Keybind;
import evernight.client.macro.Macro;
import evernight.client.render.font.FontRenderer;
import evernight.client.render.text.Translations;
import evernight.client.macro.MacroType;
import evernight.client.utils.chat.ChatUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.network.chat.ClickEvent.SuggestCommand;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent.ShowText;
import net.minecraft.network.chat.MutableComponent;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Base64.Encoder;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import evernight.client.commands.arguments.EnumArgumentType;
import evernight.client.commands.arguments.FancyStringArgument;
import evernight.client.commands.arguments.KeybindArgumentType;
import evernight.client.commands.arguments.MacroArgumentType;
import evernight.client.commands.Command;
import net.minecraft.commands.SharedSuggestionProvider;

public final class MacroCommand extends Command {
    private boolean waitingForKey;
    private String pendingMacroName;
    private MacroType pendingMacroType;

    public MacroCommand() {
        super("macro");
        ClientAccess.eventBus.subscribe(this);
    }

    private static boolean isCommandPrefix(char character) {
        return character == CommandRegistry.getPrefixCharacter();
    }

    private RequiredArgumentBuilder<SharedSuggestionProvider, ?> commandArgument() {
        return Command.argument("command", StringArgumentType.greedyString()).suggests((com.mojang.brigadier.suggestion.SuggestionProvider<SharedSuggestionProvider>) this::suggestCommands);
    }

    @Override
    public void exec(LiteralArgumentBuilder<SharedSuggestionProvider> builder) {
        LiteralArgumentBuilder<SharedSuggestionProvider> deleteBranch = this.buildMacroBranch("delete", deleteArgument -> deleteArgument.executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) deleteContext -> {
            Macro deletedMacro = deleteContext.getArgument("macro", Macro.class);
            ClientContext.macroRegistry.unregisterEntry(deletedMacro);
            String deletedName = FontRenderer.capitalize(deletedMacro.getName());
            MutableComponent deletedMessage = Component.literal(deletedName);
            deletedMessage = deletedMessage.append(Translations.ui("commands.Macro.DeletedSuffix"));
            ChatUtils.printChat(deletedMessage, ChatUtils.DEFAULT_SIGNATURE);
            return 1;
        }));
        LiteralArgumentBuilder<SharedSuggestionProvider> registrationBuilder = builder.then(deleteBranch);
        LiteralArgumentBuilder<SharedSuggestionProvider> commandsBranch = this.buildMacroBranch("commands", this::configureCommands);
        registrationBuilder = registrationBuilder.then(commandsBranch);
        LiteralArgumentBuilder<SharedSuggestionProvider> literalBuilder = Command.literal("new");
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> nameArgument = Command.argument("name", FancyStringArgument.fancyString());
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> typeArgument = Command.argument("type", new EnumArgumentType<>(MacroType.class, "Macro"));
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> keyArgument = Command.argument("key", new KeybindArgumentType());
        ArgumentBuilder<SharedSuggestionProvider, ?> createWithCommand = this.commandArgument().executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) createContext -> {
            String createdName = createContext.getArgument("name", String.class);
            String createdCommand = createContext.getArgument("command", String.class);
            MacroType createdType = createContext.getArgument("type", MacroType.class);
            Keybind createdKeybind = createContext.getArgument("key", Keybind.class);
            Macro createdMacro = createdType.create(createdName, createdKeybind);
            createdMacro.getCommands().add(createdCommand);
            ClientContext.macroRegistry.registerEntry(createdMacro);
            MutableComponent createNamedMessage = Component.literal(Translations.ui("commands.Macro.CreatedPrefix")).append(createdMacro.getDisplayComponent());
            MutableComponent createdMessage = createNamedMessage.append(Translations.ui("commands.Macro.CreatedSuffix"));
            ChatUtils.printChat(createdMessage, ChatUtils.DEFAULT_SIGNATURE);
            return 1;
        });
        ArgumentBuilder<SharedSuggestionProvider, ?> createWithKey = keyArgument.then(createWithCommand).executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) emptyCreateContext -> {
            String emptyMacroName = emptyCreateContext.getArgument("name", String.class);
            MacroType emptyMacroType = emptyCreateContext.getArgument("type", MacroType.class);
            Keybind emptyMacroKeybind = emptyCreateContext.getArgument("key", Keybind.class);
            Macro emptyMacro = emptyMacroType.create(emptyMacroName, emptyMacroKeybind);
            ClientContext.macroRegistry.registerEntry(emptyMacro);
            MutableComponent emptyNamedMessage = Component.literal(Translations.ui("commands.Macro.CreatedPrefix")).append(emptyMacro.getDisplayComponent());
            MutableComponent emptyCreatedMessage = emptyNamedMessage.append(Translations.ui("commands.Macro.CreatedSuffix"));
            ChatUtils.printChat(emptyCreatedMessage, ChatUtils.DEFAULT_SIGNATURE);
            return 1;
        });
        ArgumentBuilder<SharedSuggestionProvider, ?> captureKey = typeArgument.then(createWithKey).executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) captureContext -> {
            this.pendingMacroName = captureContext.getArgument("name", String.class);
            this.pendingMacroType = captureContext.getArgument("type", MacroType.class);
            this.waitingForKey = true;
            MutableComponent capturePromptMessage = Component.literal(Translations.ui("commands.Macro.PressKey"));
            ChatUtils.printChat(capturePromptMessage, ChatUtils.DEFAULT_SIGNATURE);
            return 1;
        });
        ArgumentBuilder<SharedSuggestionProvider, ?> newArguments = nameArgument.then(captureKey);
        ArgumentBuilder<SharedSuggestionProvider, ?> newBranch = literalBuilder.then(newArguments);
        registrationBuilder = registrationBuilder.then(newBranch);
        ArgumentBuilder<SharedSuggestionProvider, ?> listBranch = Command.literal("list").executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) listContext -> {
            int listIndex = 0;
            MutableComponent listHeaderMessage = Component.literal(Translations.ui("commands.Macro.ListHeader"));
            ChatUtils.printChat(listHeaderMessage, ChatUtils.DEFAULT_SIGNATURE);
            MacroRegistry listRegistry = ClientContext.macroRegistry;
            for (Iterator<Macro> listIterator = listRegistry.getRegistry().iterator(); listIterator.hasNext(); listIndex++) {
                Macro listedMacro = listIterator.next();
                Object[] listLineArguments = new Object[2];
                listLineArguments[0] = listedMacro.getName();
                Keybind listedKeybind = listedMacro.getKeybind();
                listLineArguments[1] = listedKeybind.getDisplayName();
                String listLine = "%s (%s)".formatted(listLineArguments);
                if (!listedMacro.isToggled()) {
                    ChatFormatting disabledColor = ChatFormatting.GRAY;
                    listLine = disabledColor + listLine;
                }
                MutableComponent listLineMessage = Component.literal(listLine);
                int listSignatureId = -listIndex;
                listSignatureId -= 2;
                ChatUtils.printChat(listLineMessage, ChatUtils.createSignature(listSignatureId));
            }
            return 0;
        });
        registrationBuilder.then(listBranch);
        LiteralArgumentBuilder<SharedSuggestionProvider> bindBranch = this.buildMacroBranch("bind", this::configureBind);
        builder.then(bindBranch);
        LiteralArgumentBuilder<SharedSuggestionProvider> toggleBranch = this.buildMacroBranch("toggle", this::configureToggle);
        builder.then(toggleBranch);
        literalBuilder = Command.literal("export");
        ArgumentBuilder<SharedSuggestionProvider, ?> exportArgument = Command.argument("macro", new MacroArgumentType()).executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) this::exportMacro);
        ArgumentBuilder<SharedSuggestionProvider, ?> exportBranch = literalBuilder.then(exportArgument);
        builder.then(exportBranch);
        ArgumentBuilder<SharedSuggestionProvider, ?> importBranch = Command.literal("import").executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) this::importMacro);
        builder.then(importBranch);
    }

    private int exportMacro(CommandContext<SharedSuggestionProvider> context) {
        Macro macro = (context.getArgument("macro", Macro.class));
        JsonObject config = new JsonObject();
        String macroName = macro.getName();
        config.addProperty("name", macroName);
        MacroType type = macro.getType();
        String typeName = type.getName();
        config.addProperty("type", typeName);
        Keybind keybind = macro.getKeybind();
        Integer boxedKeyCode = keybind.code();
        config.addProperty("key", boxedKeyCode);
        keybind = macro.getKeybind();
        boolean mouse = keybind.mouse();
        Boolean boxedMouse = mouse;
        config.addProperty("mouse", boxedMouse);
        JsonArray commandsJson = new JsonArray();
        Iterator<String> commandIterator = macro.getCommands().iterator();
        while (commandIterator.hasNext()) {
            String command = commandIterator.next();
            commandsJson.add(command);
        }
        config.add("commands", commandsJson);
        Gson gson = ClientAccess.gson;
        String json = gson.toJson(config);
        Encoder base64Encoder = Base64.getEncoder();
        Charset utf8 = StandardCharsets.UTF_8;
        byte[] jsonBytes = json.getBytes(utf8);
        String encodedConfig = base64Encoder.encodeToString(jsonBytes);
        KeyboardHandler keyboard = ClientAccess.evernightMinecraft.keyboardHandler;
        keyboard.setClipboard(encodedConfig);
        MutableComponent message = Component.literal(Translations.ui("commands.Macro.ExportedPrefix"));
        String nameForMessage = macro.getName();
        MutableComponent nameComponent = Component.literal(nameForMessage);
        ChatFormatting nameColor = ChatFormatting.GRAY;
        MutableComponent namedMessage = message.append(nameComponent.withStyle(nameColor));
        MutableComponent completedMessage = namedMessage.append(Translations.ui("commands.Macro.ExportedSuffix"));
        ChatUtils.printChat(completedMessage, ChatUtils.DEFAULT_SIGNATURE);
        return 1;
    }

    private LiteralArgumentBuilder<SharedSuggestionProvider> buildMacroBranch(
            String name, Consumer<RequiredArgumentBuilder<SharedSuggestionProvider, ?>> configureArgument) {
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> macroArgument = Command.argument("macro", new MacroArgumentType());
        configureArgument.accept(macroArgument);
        LiteralArgumentBuilder<SharedSuggestionProvider> literalBuilder = Command.literal(name);
        return literalBuilder.then(macroArgument);
    }

    private void configureCommands(RequiredArgumentBuilder<SharedSuggestionProvider, ?> macroArgument) {
        LiteralArgumentBuilder<SharedSuggestionProvider> literalBuilder = Command.literal("add");
        ArgumentBuilder<SharedSuggestionProvider, ?> addCommand = this.commandArgument().executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) addContext -> {
            Macro addMacro = addContext.getArgument("macro", Macro.class);
            String addedCommand = addContext.getArgument("command", String.class);
            if (addMacro.getType() == MacroType.HOLD) {
                int holdCommandCount = addMacro.getCommands().size();
                if (holdCommandCount >= (2)) {
                    ChatFormatting holdErrorColor = ChatFormatting.RED;
                    String holdError = holdErrorColor + Translations.ui("commands.Macro.HoldLimit");
                    MutableComponent holdErrorMessage = Component.literal(holdError);
                    ChatUtils.printChat(holdErrorMessage, ChatUtils.DEFAULT_SIGNATURE);
                    return 1;
                }
            }
            addMacro.getCommands().add(addedCommand);
            return 1;
        });
        ArgumentBuilder<SharedSuggestionProvider, ?> addBranch = literalBuilder.then(addCommand);
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> commandBranches = macroArgument.then(addBranch);
        literalBuilder = Command.literal("remove");
        ArgumentBuilder<SharedSuggestionProvider, ?> removeIndexArgument = Command.argument("index", IntegerArgumentType.integer(1)).executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) removeContext -> {
            Macro removeMacro = removeContext.getArgument("macro", Macro.class);
            Integer removeOneBasedIndex = removeContext.getArgument("index", Integer.class);
            int removeIndex = removeOneBasedIndex - 1;
            if (removeIndex < removeMacro.getCommands().size() && removeIndex >= 0
                    && !removeMacro.getCommands().isEmpty()) {
                removeMacro.getCommands().remove(removeIndex);
                return 1;
            }
            ChatFormatting removeErrorColor = ChatFormatting.RED;
            String removeErrorColorText = String.valueOf(removeErrorColor);
            ChatFormatting removeResetColor = ChatFormatting.WHITE;
            String removeResetColorText = String.valueOf(removeResetColor);
            String removeError = removeErrorColorText + Translations.ui("commands.Macro.InvalidIndex") + removeResetColorText + "\n";
            MutableComponent removeErrorMessage = Component.literal(removeError);
            removeErrorMessage.append(this.formatCommands(removeMacro));
            ChatUtils.printChat(removeErrorMessage, ChatUtils.DEFAULT_SIGNATURE);
            return 1;
        });
        ArgumentBuilder<SharedSuggestionProvider, ?> removeBranch = literalBuilder.then(removeIndexArgument);
        commandBranches = commandBranches.then(removeBranch);
        ArgumentBuilder<SharedSuggestionProvider, ?> clearBranch = Command.literal("clear").executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) clearContext -> {
            Macro clearMacro = clearContext.getArgument("macro", Macro.class);
            clearMacro.getCommands().clear();
            return 1;
        });
        commandBranches = commandBranches.then(clearBranch);
        literalBuilder = Command.literal("edit");
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> editIndexArgument = Command.argument("index", IntegerArgumentType.integer(1));
        ArgumentBuilder<SharedSuggestionProvider, ?> editCommandArgument = this.commandArgument().executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) editContext -> {
            Macro editMacro = editContext.getArgument("macro", Macro.class);
            String editedCommand = editContext.getArgument("command", String.class);
            Integer editOneBasedIndex = editContext.getArgument("index", Integer.class);
            int editIndex = editOneBasedIndex - 1;
            if (editIndex >= editMacro.getCommands().size()) {
                ChatFormatting editErrorColor = ChatFormatting.RED;
                String editErrorColorText = String.valueOf(editErrorColor);
                ChatFormatting editResetColor = ChatFormatting.WHITE;
                String editResetColorText = String.valueOf(editResetColor);
                String editError = editErrorColorText + Translations.ui("commands.Macro.InvalidIndex") + editResetColorText + "\n";
                MutableComponent editErrorMessage = Component.literal(editError);
                editErrorMessage.append(this.formatCommands(editMacro));
                ChatUtils.printChat(editErrorMessage, ChatUtils.DEFAULT_SIGNATURE);
                return 1;
            } else {
                editMacro.getCommands().set(editIndex, editedCommand);
                return 1;
            }
        });
        ArgumentBuilder<SharedSuggestionProvider, ?> editArguments = editIndexArgument.then(editCommandArgument);
        ArgumentBuilder<SharedSuggestionProvider, ?> editBranch = literalBuilder.then(editArguments);
        commandBranches.then(editBranch).executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) showContext -> {
            Macro shownMacro = showContext.getArgument("macro", Macro.class);
            Component commandListMessage = this.formatCommands(shownMacro);
            ChatUtils.printChat(commandListMessage, ChatUtils.DEFAULT_SIGNATURE);
            return 1;
        });
    }

    private Component formatCommands(Macro macro) {
        String header = macro.getName() + Translations.ui("commands.Macro.CommandListHeader");
        MutableComponent message = Component.literal(header);
        int lineNumber = 1;
        while (lineNumber <= macro.getCommands().size()) {
            String lineNumberText = String.valueOf(lineNumber);
            message.append(lineNumberText);
            message.append(". ");
            String command = macro.getCommands().get(lineNumber - 1);
            message.append(command);
            message.append(" ");
            message.append(this.formatEditAction(macro, lineNumber));
            message.append(" ");
            message.append(this.formatRemoveAction(macro, lineNumber));
            if (lineNumber != macro.getCommands().size()) {
                message.append("\n");
            }
            lineNumber++;
        }
        return message;
    }

    private Component formatEditAction(Macro macro, int lineNumber) {
        Object[] commandArguments = new Object[2];
        commandArguments[0] = macro.getName();
        commandArguments[1] = lineNumber;
        String suggestedCommand = ";macro commands %s edit %d ".formatted(commandArguments);
        String hoverText = Translations.ui("commands.Macro.ClickToEdit");
        MutableComponent labelComponent = Component.literal(Translations.ui("commands.Macro.EditLabel"));
        ChatFormatting labelColor = ChatFormatting.GRAY;
        int color = labelColor.getColor();
        return labelComponent.withColor(color).withStyle(style -> style.withClickEvent(new SuggestCommand(suggestedCommand))).withStyle(hoverStyle -> {
            return hoverStyle.withHoverEvent(new ShowText(Component.literal(hoverText)));
        });
    }

    private void configureToggle(RequiredArgumentBuilder<SharedSuggestionProvider, ?> macroArgument) {
        ArgumentBuilder<SharedSuggestionProvider, ?> setStateArgument = Command.argument("state", BoolArgumentType.bool()).executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) setContext -> {
            Macro setMacro = setContext.getArgument("macro", Macro.class);
            boolean requestedState = BoolArgumentType.getBool(setContext, "state");
            setMacro.setToggled(requestedState);
            String setStateText = setMacro.isToggled()
                    ? Translations.ui("commands.Macro.StateEnabled")
                    : Translations.ui("commands.Macro.StateDisabled");
            Object[] setMessageArguments = new Object[2];
            setMessageArguments[0] = setMacro.getName();
            setMessageArguments[1] = setStateText;
            String setMessageText = Translations.format("commands.Macro.Toggled", setMessageArguments);
            MutableComponent setMessage = Component.literal(setMessageText);
            ChatUtils.printChat(setMessage, ChatUtils.DEFAULT_SIGNATURE);
            return 1;
        });
        macroArgument.then(setStateArgument).executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) toggleContext -> {
            Macro toggledMacro = toggleContext.getArgument("macro", Macro.class);
            boolean nextState = !toggledMacro.isToggled();
            toggledMacro.setToggled(nextState);
            String toggleStateText = toggledMacro.isToggled()
                    ? Translations.ui("commands.Macro.StateEnabled")
                    : Translations.ui("commands.Macro.StateDisabled");
            Object[] toggleMessageArguments = new Object[2];
            toggleMessageArguments[0] = toggledMacro.getName();
            toggleMessageArguments[1] = toggleStateText;
            String toggleMessageText = Translations.format("commands.Macro.Toggled", toggleMessageArguments);
            MutableComponent toggleMessage = Component.literal(toggleMessageText);
            ChatUtils.printChat(toggleMessage, ChatUtils.DEFAULT_SIGNATURE);
            return 1;
        });
    }

    private CompletableFuture<Suggestions> suggestCommands(CommandContext<SharedSuggestionProvider> context, SuggestionsBuilder builder) {
        try {
            int absoluteStart = builder.getStart();
            int relativeCursor = 0;
            StringBuilder commandText = new StringBuilder();
            String remaining = builder.getRemaining();
            for (char character : remaining.toCharArray()) {
                relativeCursor++;
                if (isCommandPrefix(character) || (relativeCursor == 1 && character == ' ')) {
                    absoluteStart += relativeCursor;
                    relativeCursor = 0;
                    commandText.setLength(0);
                } else {
                    commandText.append(character);
                }
            }
            int completionCursor = relativeCursor;
            int completionOffset = absoluteStart;
            CommandDispatcher<SharedSuggestionProvider> completionDispatcher = CommandRegistry.commandDispatcher;
            CommandDispatcher<SharedSuggestionProvider> parseDispatcher = CommandRegistry.commandDispatcher;
            String command = commandText.toString();
            SharedSuggestionProvider commandSource = null;
            ParseResults<SharedSuggestionProvider> parseResults = parseDispatcher.parse(command, commandSource);
            return completionDispatcher.getCompletionSuggestions(parseResults, completionCursor).thenApply((Function<Suggestions, Suggestions>) suggestions -> {
                StringRange range = suggestions.getRange();
                range = new StringRange(range.getStart() + completionOffset, range.getEnd() + completionOffset);
                List<Suggestion> shiftedSuggestions = suggestions.getList().stream().map(suggestion -> {
                    StringRange shiftedRange = new StringRange(suggestion.getRange().getStart() + completionOffset,
                            suggestion.getRange().getEnd() + completionOffset);
                    return new Suggestion(shiftedRange, suggestion.getText(), suggestion.getTooltip());
                }).toList();
                return new Suggestions(range, shiftedSuggestions);
            });
        } catch (Exception suggestionFailure) {
            return builder.buildFuture();
        }
    }

    @EventHandler
    private void onInputPress(InputPressEvent event) {
        if (this.waitingForKey && this.pendingMacroType != null && this.pendingMacroName != null) {
            MacroType capturedType = this.pendingMacroType;
            String capturedName = this.pendingMacroName;
            Keybind keybind = new Keybind(event.getCode(), Keybind.Mode.TOGGLE, event.isMouse());
            Macro macro = capturedType.create(capturedName, keybind);
            ClientContext.macroRegistry.registerEntry(macro);
            MutableComponent namedMessage = Component.literal(Translations.ui("commands.Macro.CreatedPrefix")).append(macro.getDisplayComponent());
            MutableComponent createdMessage = namedMessage.append(Translations.ui("commands.Macro.CreatedSuffix"));
            ChatUtils.printChat(createdMessage, ChatUtils.DEFAULT_SIGNATURE);
            this.waitingForKey = false;
        }
    }

    private Component formatRemoveAction(Macro macro, int lineNumber) {
        Object[] commandArguments = new Object[2];
        commandArguments[0] = macro.getName();
        commandArguments[1] = lineNumber;
        String suggestedCommand = ";macro commands %s remove %d ".formatted(commandArguments);
        String hoverText = Translations.ui("commands.Macro.ClickToRemove");
        MutableComponent labelComponent = Component.literal(Translations.ui("commands.Macro.RemoveLabel"));
        ChatFormatting labelColor = ChatFormatting.GRAY;
        int color = labelColor.getColor();
        return labelComponent.withColor(color).withStyle(style -> style.withClickEvent(new SuggestCommand(suggestedCommand))).withStyle(hoverStyle -> {
            return hoverStyle.withHoverEvent(new ShowText(Component.literal(hoverText)));
        });
    }

    private void configureBind(RequiredArgumentBuilder<SharedSuggestionProvider, ?> macroArgument) {
        ArgumentBuilder<SharedSuggestionProvider, ?> keyArgument = Command.argument("key", new KeybindArgumentType()).executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) bindContext -> {
            Macro previousMacro = bindContext.getArgument("macro", Macro.class);
            Keybind newKeybind = bindContext.getArgument("key", Keybind.class);
            MacroType previousType = previousMacro.getType();
            String previousName = previousMacro.getName();
            Macro replacementMacro = previousType.create(previousName, newKeybind);
            boolean previousToggleState = previousMacro.isToggled();
            replacementMacro.setToggled(previousToggleState);
            previousMacro.getCommands().forEach((Consumer<String>) copiedCommand -> {
                replacementMacro.getCommands().add(copiedCommand);
            });
            ClientContext.macroRegistry.unregisterEntry(previousMacro);
            ClientContext.macroRegistry.registerEntry(replacementMacro);
            Object[] bindMessageArguments = new Object[2];
            bindMessageArguments[0] = previousMacro.getName();
            bindMessageArguments[1] = newKeybind.getDisplayName();
            String bindMessageText = Translations.format("commands.Macro.KeyChanged", bindMessageArguments);
            MutableComponent bindMessage = Component.literal(bindMessageText);
            ChatUtils.printChat(bindMessage, ChatUtils.DEFAULT_SIGNATURE);
            return 1;
        });
        macroArgument.then(keyArgument).executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) describeContext -> {
            Macro describedMacro = describeContext.getArgument("macro", Macro.class);
            Object[] describeArguments = new Object[2];
            describeArguments[0] = describedMacro.getName();
            Keybind describedKeybind = describedMacro.getKeybind();
            describeArguments[1] = describedKeybind.getDisplayName();
            String description = "%s (%s)".formatted(describeArguments);
            if (!describedMacro.isToggled()) {
                ChatFormatting disabledColor = ChatFormatting.GRAY;
                description = disabledColor + description;
            }
            description = Translations.ui("commands.Macro.DescribePrefix") + description;
            MutableComponent descriptionMessage = Component.literal(description);
            ChatUtils.printChat(descriptionMessage, ChatUtils.DEFAULT_SIGNATURE);
            return 1;
        });
    }

    private int importMacro(CommandContext<SharedSuggestionProvider> context) {
        KeyboardHandler keyboard = ClientAccess.evernightMinecraft.keyboardHandler;
        String clipboard = keyboard.getClipboard();
        try {
            String decodedJson = new String(Base64.getDecoder().decode(clipboard.getBytes()));
            JsonObject config = (JsonObject) JsonParser.parseString(decodedJson);
            String[] requiredFields = new String[5];
            requiredFields[0] = "name";
            requiredFields[1] = "type";
            requiredFields[(2)] = "key";
            requiredFields[(3)] = "mouse";
            requiredFields[(4)] = "commands";
            if (!JsonUtils.hasProperties(config, requiredFields)) {
                throw new RuntimeException();
            }
            JsonElement typeElement = config.get("type");
            String typeName = typeElement.getAsString();
            MacroType type = MacroType.fromName(typeName);
            JsonElement nameElement = config.get("name");
            String name = nameElement.getAsString();
            JsonElement keyElement = config.get("key");
            int keyCode = keyElement.getAsInt();
            JsonElement mouseElement = config.get("mouse");
            boolean mouse = mouseElement.getAsBoolean();
            Keybind keybind = Keybind.toggle(keyCode, mouse);
            Macro macro = type.create(name, keybind);
            JsonElement commandsElement = config.get("commands");
            JsonArray commandsJson = commandsElement.getAsJsonArray();
            Iterator<JsonElement> commandIterator = commandsJson.iterator();
            while (commandIterator.hasNext()) {
                JsonElement commandElement = commandIterator.next();
                List<String> commands = macro.getCommands();
                commands.add(commandElement.getAsString());
            }
            if (type == MacroType.HOLD) {
                while (true) {
                    int holdCommandCount = macro.getCommands().size();
                    if (holdCommandCount <= (2)) {
                        break;
                    }
                    macro.getCommands().removeLast();
                }
            }
            Optional<Macro> existingMacro = ClientContext.macroRegistry.findFirst(candidateMacro -> {
                String candidateName = candidateMacro.getName();
                String importedName = macro.getName();
                return candidateName.equalsIgnoreCase(importedName);
            });
            MacroRegistry registryForRemoval = ClientContext.macroRegistry;
            existingMacro.ifPresent(registryForRemoval::unregisterEntry);
            ClientContext.macroRegistry.registerEntry(macro);
            MutableComponent message = Component.literal(Translations.ui("commands.Macro.ImportedPrefix"));
            String nameForMessage = macro.getName();
            MutableComponent nameComponent = Component.literal(nameForMessage);
            ChatFormatting nameColor = ChatFormatting.GRAY;
            MutableComponent namedMessage = message.append(nameComponent.withStyle(nameColor));
            MutableComponent completedMessage = namedMessage.append(Translations.ui("commands.Macro.ImportedSuffix"));
            ChatUtils.printChat(completedMessage, ChatUtils.DEFAULT_SIGNATURE);
        } catch (Throwable importFailure) {
            MutableComponent errorMessage = Component.literal(Translations.ui("commands.Macro.ImportFailed"));
            ChatUtils.printChat(errorMessage, ChatUtils.DEFAULT_SIGNATURE, ChatUtils.MessagePriority.MID);
        }
        return 1;
    }
}
