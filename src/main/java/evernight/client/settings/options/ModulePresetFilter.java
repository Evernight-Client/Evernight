package evernight.client.settings.options;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import evernight.client.ClientContext;
import evernight.client.config.legacy.LegacyConfigMigrations;
import evernight.client.managers.registry.AbstractRegistry;
import evernight.client.modules.Module;
import evernight.client.modules.render.LogoutSpots.LogoutSpotsModule;

import java.util.ArrayList;
import java.util.List;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.function.Predicate;

public final class ModulePresetFilter {
    public static final ModulePresetFilter INSTANCE = new ModulePresetFilter();

    private ModulePresetFilter() {
    }

    public void retainScalarSettings(JsonObject modulesJson) {
        for (JsonElement moduleElement : modulesJson.asMap().values()) {
            if (moduleElement instanceof JsonObject moduleJson) {
                moduleJson.remove("key");
                if (moduleJson.has("settings")) {
                    JsonElement settingsElement = moduleJson.get("settings");
                    if (settingsElement.isJsonObject()) {
                        List<String> nestedSettingKeys = new ArrayList<>();
                        JsonObject settingsJson = settingsElement.getAsJsonObject();
                        for (Entry<String, JsonElement> settingEntry : settingsJson.asMap().entrySet()) {
                            JsonElement settingValue = settingEntry.getValue();
                            if (settingValue.isJsonObject()) {
                                nestedSettingKeys.add(settingEntry.getKey());
                            }
                        }
                        for (String removalKey : nestedSettingKeys) {
                            JsonObject removalSettingsJson = settingsElement.getAsJsonObject();
                            removalSettingsJson.remove(removalKey);
                        }
                    }
                }
            }
        }
    }

    public void retainModuleSettings(JsonObject modulesJson, Predicate<Module> includedModules) {
        for (String moduleName : modulesJson.asMap().keySet()) {
            if (modulesJson.get(moduleName) instanceof JsonObject moduleJson) {
                AbstractRegistry<Module> modules = ClientContext.moduleRegistry;
                Predicate<Module> modulePredicate = module -> {
                    return module.getConfigName().equals(LegacyConfigMigrations.canonicalModuleName(moduleName));
                };
                Optional<Module> matchingModule = modules.findFirst(modulePredicate);
                if (!matchingModule.isEmpty()) {
                    boolean includeModule = includedModules.test(matchingModule.get());
                    if (!includeModule || matchingModule.orElse(null) instanceof LogoutSpotsModule) {
                        moduleJson.remove("enabled");
                    }
                    moduleJson.remove("key");
                    if (moduleJson.has("settings")) {
                        JsonElement settingsElement = moduleJson.get("settings");
                        if (settingsElement.isJsonObject()) {
                            List<String> filteredSettingKeys = new ArrayList<>();
                            JsonObject settingsJson = settingsElement.getAsJsonObject();
                            for (Entry<String, JsonElement> settingEntry : settingsJson.asMap().entrySet()) {
                                if (includeModule) {
                                    break;
                                }
                                String settingName = settingEntry.getKey();
                                JsonElement settingValue = settingEntry.getValue();
                                if (!this.isVisualSetting(settingName, settingValue)) {
                                    filteredSettingKeys.add(settingName);
                                }
                            }
                            for (String removalKey : filteredSettingKeys) {
                                JsonObject removalSettingsJson = settingsElement.getAsJsonObject();
                                removalSettingsJson.remove(removalKey);
                            }
                        }
                    }
                }
            }
        }
    }

    public void retainKeyBindings(JsonObject modulesJson) {
        for (JsonElement moduleElement : modulesJson.asMap().values()) {
            if (moduleElement instanceof JsonObject moduleJson) {
                moduleJson.remove("enabled");
                moduleJson.remove("settings");
            }
        }
    }

    public boolean isVisualSetting(String settingName, JsonElement settingValue) {
        return settingName.equalsIgnoreCase("render") || settingName.equalsIgnoreCase("linewidth") || settingValue.isJsonObject();
    }
}
