package evernight.client.commands.player.Autopot;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import evernight.client.ClientContext;
import evernight.client.managers.task.TaskScheduler;
import evernight.client.modules.combat.AutoPot.AutoPotModule;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.alchemy.Potion;

import java.util.Collections;
import java.util.Set;
import evernight.client.commands.arguments.RegistryEntryArgument;
import evernight.client.commands.Command;
import net.minecraft.commands.SharedSuggestionProvider;

public final class AutopotCommand extends Command {
    private static final AutoPotModule AUTO_POT;

    static {
        AUTO_POT = ClientContext.getModule(AutoPotModule.class);
    }

    public AutopotCommand() {
        super("autopot");
    }

    @Override
    public void exec(LiteralArgumentBuilder<SharedSuggestionProvider> builder) {
        LiteralArgumentBuilder<SharedSuggestionProvider> throwBranch = Command.literal("throw");
        Registry<Potion> potionRegistry = BuiltInRegistries.POTION;
        ArgumentType<?> potionArgument = RegistryEntryArgument.registry(potionRegistry);
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> effectArgument = Command.argument("effect", potionArgument);
        com.mojang.brigadier.Command<SharedSuggestionProvider> throwHandler = this::executeThrow;
        ArgumentBuilder<SharedSuggestionProvider, ?> effectBranch = effectArgument.executes(throwHandler);
        ArgumentBuilder<SharedSuggestionProvider, ?> configuredThrowBranch = throwBranch.then(effectBranch);
        builder.then(configuredThrowBranch);
    }

    private int executeThrow(CommandContext<SharedSuggestionProvider> context) {
        Potion potion = context.getArgument("effect", Potion.class);
        TaskScheduler scheduler = ClientContext.taskScheduler;
        Runnable throwTask = () -> {
            AutoPotModule autoPot = AUTO_POT;
            if (!autoPot.hasNearbySplashPotion()) {
                autoPot = AUTO_POT;
                Set<Potion> allowedPotions = Collections.singleton(potion);
                autoPot.throwPotion(allowedPotions);
            }
        };
        scheduler.scheduleRotationTask(throwTask, 0);
        return 1;
    }
}