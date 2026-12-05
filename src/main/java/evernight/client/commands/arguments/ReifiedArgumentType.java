package evernight.client.commands.arguments;

import com.mojang.brigadier.arguments.ArgumentType;

public interface ReifiedArgumentType<T> extends ArgumentType<T> {
    Class<T> getReifiedType();
}
