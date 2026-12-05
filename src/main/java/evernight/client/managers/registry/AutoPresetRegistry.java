package evernight.client.managers.registry;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import evernight.client.ClientAccess;
import evernight.client.ClientContext;
import evernight.client.events.network.ConnectScreenConnectEvent;
import evernight.client.events.core.EventHandler;
import evernight.client.render.text.Translations;
import evernight.client.settings.core.JsonConfigurable;
import evernight.client.settings.options.PresetCategory;
import evernight.client.utils.chat.ChatUtils;
import evernight.client.utils.network.AutoPresetServerEntry;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;

import java.nio.file.Path;
import java.util.*;
import java.util.Map.Entry;
import java.util.concurrent.atomic.AtomicInteger;
import evernight.client.managers.config.ConfigurationManager;
import evernight.client.managers.task.TaskScheduler;

public final class AutoPresetRegistry implements ClientAccess, JsonConfigurable {
    private final Map<String, AutoPresetServerEntry> serverSettings = new HashMap<>();
    private String lastServer;

    public AutoPresetRegistry() {
        ClientAccess.eventBus.subscribe(this);
    }

    public Collection<String> getServers() {
        return this.serverSettings.keySet();
    }

    @Override
    public void fromJson(JsonElement json) {
        JsonObject root = json.getAsJsonObject();
        Iterator<Entry<String, JsonElement>> serverIterator = root.entrySet().iterator();
        while (serverIterator.hasNext()) {
            Entry<String, JsonElement> serverEntry = serverIterator.next();
            String server = serverEntry.getKey();
            JsonElement serverJson = serverEntry.getValue();
            JsonObject settingsJson = serverJson.getAsJsonObject();
            Iterator<Entry<String, JsonElement>> settingIterator = settingsJson.entrySet().iterator();
            while (settingIterator.hasNext()) {
                Entry<String, JsonElement> settingEntry = settingIterator.next();
                String categoryName = settingEntry.getKey();
                PresetCategory category = PresetCategory.findByName(categoryName);
                JsonElement presetJson = settingEntry.getValue();
                String presetName = presetJson.getAsString();
                if (category != null) {
                    this.setPreset(server, category, presetName);
                }
            }
            if (settingsJson.has("kit")) {
                JsonElement kitJson = settingsJson.get("kit");
                this.setKit(server, kitJson.getAsString());
            }
        }
    }

    @Override
    public JsonElement toJson() {
        JsonObject root = new JsonObject();
        Iterator<AutoPresetServerEntry> serverIterator = this.serverSettings.values().iterator();
        while (serverIterator.hasNext()) {
            AutoPresetServerEntry serverSettings = serverIterator.next();
            JsonObject settingsJson = new JsonObject();
            Iterator<Entry<PresetCategory, String>> presetIterator = serverSettings.getPresets().entrySet().iterator();
            while (presetIterator.hasNext()) {
                Entry<PresetCategory, String> presetEntry = presetIterator.next();
                PresetCategory category = presetEntry.getKey();
                String categoryKey = category.getName().toLowerCase(Locale.ROOT);
                String presetName = presetEntry.getValue();
                settingsJson.addProperty(categoryKey, presetName);
            }
            if (serverSettings.hasKit()) {
                String kitName = serverSettings.getKitName();
                settingsJson.addProperty("kit", kitName);
            }
            String serverName = serverSettings.getServer();
            root.add(serverName, settingsJson);
        }
        return root;
    }

    public boolean removeKit(String server) {
        AutoPresetServerEntry settings = this.serverSettings.get(server);
        if (settings == null) {
            return false;
        }
        settings.setKitName(null);
        return true;
    }

    @Override
    public String getConfigName() {
        Path presetDirectoryName = ConfigurationManager.PRESETS_DIRECTORY.getFileName();
        return presetDirectoryName.resolve("auto.json").toString();
    }

    public boolean removePreset(String server, PresetCategory category) {
        AutoPresetServerEntry settings = this.serverSettings.get(server);
        if (settings == null) {
            return false;
        }
        return settings.getPresets().remove(category) != null;
    }

    public void setPreset(String server, PresetCategory category, String presetName) {
        AutoPresetServerEntry settings = this.serverSettings.computeIfAbsent(server, ignoredServer -> new AutoPresetServerEntry(server));
        settings.getPresets().put(category, presetName);
    }

    @EventHandler
    public void onConnectScreenConnectEvent(ConnectScreenConnectEvent event) {
        String serverAddress = event.getServerAddress();
        String previousServer = this.lastServer;
        if (!serverAddress.equalsIgnoreCase(previousServer)) {
            this.lastServer = event.getServerAddress();
            AutoPresetServerEntry settings = this.serverSettings.get(this.lastServer);
            if (settings != null) {
                AtomicInteger messageCounter = new AtomicInteger(-2);
                settings.getPresets().forEach((category, presetName) -> {
                    ConfigurationManager configurationManager = ClientContext.configurationManager;
                    PresetRegistry presetRegistry = configurationManager.getPresetRegistry(category);
                    presetRegistry.applyPreset(presetName);
                    TaskScheduler schedulerForPreset = ClientContext.taskScheduler;
                    Runnable messageForPreset = () -> {
                        int messageId = messageCounter.getAndDecrement();
                        MessageSignature signature = ChatUtils.createSignature(messageId);
                        String messageText = Translations.format("chat.PresetLoaded", presetName);
                        ChatUtils.printChat(Component.literal(messageText), signature);
                    };
                    schedulerForPreset.scheduleRotationTask(messageForPreset, 0);
                });
                if (settings.hasKit()) {
                    String kitName = settings.getKitName();
                    ClientContext.kitRegistry.findFirst(kit -> kit.getName().equalsIgnoreCase(kitName))
                            .ifPresent(matchingKit -> {
                                KitRegistry kitRegistry = ClientContext.kitRegistry;
                                kitRegistry.setCurrentKitName(kitName);
                                TaskScheduler schedulerForKit = ClientContext.taskScheduler;
                                Runnable messageForKit = () -> {
                                    int messageId = messageCounter.getAndDecrement();
                                    MessageSignature signature = ChatUtils.createSignature(messageId);
                                    String messageText = Translations.format("chat.KitLoaded", kitName);
                                    ChatUtils.printChat(Component.literal(messageText), signature);
                                };
                                schedulerForKit.scheduleRunTickTask(messageForKit);
                            });
                }
            }
        }
    }

    public boolean removeServer(String server) {
        return this.serverSettings.remove(server) != null;
    }

    public void setKit(String server, String kitName) {
        AutoPresetServerEntry settings = this.serverSettings.computeIfAbsent(server, ignoredServer -> new AutoPresetServerEntry(server));
        settings.setKitName(kitName);
    }
}
