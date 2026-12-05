package evernight.client.config.json;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import evernight.client.settings.core.NamedEntry;

public final class EnumJsonConverter<E extends Enum<E>> {
    private final Class<E> enumClass;

    public EnumJsonConverter(Class<E> enumClass) {
        this.enumClass = enumClass;
    }

    public static int findSelectableIndex(Enum<?> value) {
        int index = 0;
        Object[] constants = value.getDeclaringClass().getEnumConstants();
        while (true) {
            if (index >= constants.length) {
                return -1;
            }
            Enum<?> candidate = (Enum<?>) constants[index];
            String candidateName = candidate.name();
            String valueName = value.name();
            if (candidateName.equalsIgnoreCase(valueName)) {
                return index;
            }
            index++;
        }
    }

    public static Enum<?> nextValue(Enum<?> value) {
        int currentIndex = findSelectableIndex(value);
        Object[] constants = value.getDeclaringClass().getEnumConstants();
        for (int index = 0; index < constants.length; index++) {
            if (index > currentIndex) {
                return (Enum<?>) constants[index];
            }
        }
        return (Enum<?>) constants[0];
    }

    public static String getName(Enum<?> value) {
        if (value instanceof NamedEntry namedValue) {
            return namedValue.getName();
        } else {
            throw new IllegalArgumentException();
        }
    }

    public JsonElement toJson(Enum<?> value) {
        if (value instanceof NamedEntry namedValue) {
            return new JsonPrimitive(namedValue.getName());
        } else {
            throw new IllegalArgumentException();
        }
    }

    public E fromJson(JsonElement json) {
        for (E candidate : this.enumClass.getEnumConstants()) {
            if (!(candidate instanceof NamedEntry namedCandidate)) {
                throw new IllegalArgumentException();
            }
            String jsonName = json.getAsString();
            String candidateName = namedCandidate.getName();
            if (jsonName.equalsIgnoreCase(candidateName)) {
                return candidate;
            }
        }
        return this.enumClass.getEnumConstants()[0];
    }
}
