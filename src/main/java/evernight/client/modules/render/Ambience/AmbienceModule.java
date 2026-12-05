package evernight.client.modules.render.Ambience;

import com.mojang.blaze3d.pipeline.RenderTarget;
import evernight.client.ClientAccess;
import evernight.client.ClientContext;
import evernight.client.events.core.EventHandler;
import evernight.client.events.player.LocalPlayerTickEvent;
import evernight.client.events.render.WorldRenderEvent;
import evernight.client.managers.registry.ShaderRegistry;
import evernight.client.modules.Module;
import evernight.client.modules.ModuleCategory;
import evernight.client.render.util.GameOptionsOverrides;
import evernight.client.render.util.RenderUtils;
import evernight.client.render.shader.MotionBlurPipeline;
import evernight.client.render.shader.ShaderPass;
import evernight.mixin.minecraft.world.DimensionTypeAccessor;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.Holder;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.biome.Biome.Precipitation;

import java.awt.*;
import java.time.Clock;
import java.time.LocalTime;
import java.util.function.Predicate;
import java.util.function.Supplier;
import evernight.client.settings.core.NamedEntry;
import evernight.client.settings.core.Setting;
import evernight.client.settings.types.BooleanSetting;
import evernight.client.settings.types.ColorSetting;
import evernight.client.settings.types.EnumSetting;
import evernight.client.settings.types.NumberSetting;

public class AmbienceModule extends Module {
    /** World tick of the in-game midnight; the clock starts the day at tick 0 == 06:00. */
    private static final long MIDNIGHT_TICKS = 18000L;
    public final Setting<BrightnessChoice> brightnessSetting;
    public final Setting<Color> colorSetting;
    public final Setting<Boolean> occlusionSetting;
    public final Setting<Color> occlusionColorSetting;
    public final Setting<Boolean> worldTimeSetting;
    public final Setting<Boolean> worldWeatherSetting;
    public final Setting<WeatherChoice> weatherSetting;
    public final Setting<Boolean> weatherAlwaysSetting;
    public final Setting<Integer> opacitySetting;
    public final Setting<Boolean> fieldDepthSetting;
    public final Setting<Float> strengthSetting;
    public final Setting<Boolean> motionBlurSetting;
    public final Setting<Integer> motionStrengthSetting;
    public final Setting<MotionBlurQuality> motionQualitySetting;
    final Setting<Boolean> syncSetting;
    private final MotionBlurController motionBlurController = new MotionBlurController();
    private final Setting<Float> timeSetting;
    private RenderTarget depthRenderTarget;
    private AmbienceModule.BrightnessChoice previousBrightness;
    private double savedGamma;
    private boolean weatherOverrideSuppressed;
    private ServerTimeSnapshot serverTimeSnapshot;

    public AmbienceModule() {
        super(
                "Ambience",
                ModuleCategory.RENDER,
                "fullbright");
        this.brightnessSetting = this.add(new EnumSetting<>("Brightness", AmbienceModule.BrightnessChoice.GAMMA));
        Predicate<Object> screenColorVisibility = ignored -> this.brightnessSetting.getValue() == AmbienceModule.BrightnessChoice.SCREEN;
        this.colorSetting = this.add(new ColorSetting("Color", new Color(-1, true), screenColorVisibility));
        Predicate<Object> occlusionVisibility = ignored -> (this.brightnessSetting.getValue()).supportsOcclusion();
        this.occlusionSetting = this.add(new BooleanSetting("Occlusion", false, occlusionVisibility).markVisibilityDependency());
        this.occlusionColorSetting = this.add(new ColorSetting("Color", new Color(-1, true)).dependsOn(this.occlusionSetting));
        this.worldTimeSetting = this.add(new BooleanSetting("WorldTime", false).markVisibilityDependency());
        this.syncSetting = this.add(new BooleanSetting("Sync", false).dependsOn(this.worldTimeSetting));
        Predicate<Object> timeVisibility = ignored -> this.worldTimeSetting.isExpanded() && !this.syncSetting.getValue();
        this.timeSetting = this.add(new NumberSetting<>("Time", 0.0F, 0.0F, 24.0F, timeVisibility).withUnit("h"));
        this.worldWeatherSetting = this.add(new BooleanSetting("WorldWeather", false).markVisibilityDependency());
        this.weatherSetting = this.add(new EnumSetting<>("Weather", AmbienceModule.WeatherChoice.CLEAR).dependsOn(this.worldWeatherSetting));
        Predicate<Object> alwaysVisibility = ignored -> (this.weatherSetting.getValue()).supportsPrecipitation();
        this.weatherAlwaysSetting = this.add(new BooleanSetting("Always", false, alwaysVisibility).dependsOn(this.worldWeatherSetting));
        this.opacitySetting = this.add(new NumberSetting<>("Opacity", 100, 0, 100).withUnit("%").dependsOn(this.worldWeatherSetting));
        this.fieldDepthSetting = this.add(new BooleanSetting("FieldDepth", false).markVisibilityDependency());
        this.strengthSetting = this.add(new NumberSetting<>("Strength", 10.0F, 1.0F, 20.0F).dependsOn(this.fieldDepthSetting));
        this.motionBlurSetting = this.add(new BooleanSetting("MotionBlur", false).markVisibilityDependency());
        this.motionStrengthSetting = this.add(
                new NumberSetting<>("MotionStrength", 50, 0, 400).withUnit("%").dependsOn(this.motionBlurSetting));
        this.motionQualitySetting = this.add(
                new EnumSetting<>("MotionQuality", AmbienceModule.MotionBlurQuality.MEDIUM).dependsOn(this.motionBlurSetting));
        Setting<BrightnessChoice> brightnessForCallback = this.brightnessSetting;
        Runnable brightnessChangeCallback = () -> {
            AmbienceModule.BrightnessChoice previousBrightnessCapture = this.previousBrightness;
            Setting<BrightnessChoice> changedBrightnessOption = this.brightnessSetting;
            if (previousBrightnessCapture != changedBrightnessOption.getValue() && this.previousBrightness
                    == AmbienceModule.BrightnessChoice.GAMMA) {
                OptionInstance<Double> restoreGammaOption = ClientAccess.evernightMinecraft.options.gamma();
                double gammaToRestore = this.savedGamma;
                GameOptionsOverrides.forceSetOptionValue(restoreGammaOption, gammaToRestore);
            } else {
                OptionInstance<Double> captureGammaOption = ClientAccess.evernightMinecraft.options.gamma();
                this.savedGamma = captureGammaOption.get();
            }
            this.previousBrightness = this.brightnessSetting.getValue();
            if (!this.isWorldUnavailable()) {
                LocalPlayer playerToCheck = ClientAccess.evernightMinecraft.player;
                Holder<MobEffect> effectToCheck = MobEffects.NIGHT_VISION;
                if (playerToCheck.hasEffect(effectToCheck)) {
                    LocalPlayer playerForEffect = ClientAccess.evernightMinecraft.player;
                    Holder<MobEffect> effectToGet = MobEffects.NIGHT_VISION;
                    MobEffectInstance nightVisionEffect = playerForEffect.getEffect(effectToGet);
                    int effectAmplifier = nightVisionEffect.getAmplifier();
                    int expectedAmplifier = 68;
                    if (effectAmplifier == expectedAmplifier) {
                        LocalPlayer playerForRemoval = ClientAccess.evernightMinecraft.player;
                        Holder<MobEffect> effectToRemove = MobEffects.NIGHT_VISION;
                        playerForRemoval.removeEffect(effectToRemove);
                    }
                }
            }
        };
        brightnessForCallback.setChangeCallback(brightnessChangeCallback);
        Setting<Boolean> worldTimeForCallback = this.worldTimeSetting;
        Runnable worldTimeChangeCallback = () -> {
            Setting<Boolean> worldTimeOption = this.worldTimeSetting;
            if (worldTimeOption.getValue()) {
                return;
            }
            if (this.serverTimeSnapshot != null && ClientAccess.evernightMinecraft.level != null) {
                ClientAccess.evernightMinecraft.level.setTimeFromServer(
                        this.serverTimeSnapshot.gameTime(), this.serverTimeSnapshot.dayTime(), false);
                this.serverTimeSnapshot = null;
            }
        };
        worldTimeForCallback.setChangeCallback(worldTimeChangeCallback);
        this.previousBrightness = this.brightnessSetting.getValue();
        this.occlusionColorSetting.setConfigName("OcclusionColor");
        this.setDrawn(false);
    }

    private static int getNightVisionAmplifier() {
        return 68;
    }

    @Override
    public void onEnable() {
        Options options = ClientAccess.evernightMinecraft.options;
        OptionInstance<Double> gammaOption = options.gamma();
        this.savedGamma = gammaOption.get();
        if (ClientAccess.evernightMinecraft.level != null) {
            this.serverTimeSnapshot = new ServerTimeSnapshot(
                    ClientAccess.evernightMinecraft.level.getGameTime(), ClientAccess.evernightMinecraft.level.getDayTime()
            );
        } else {
            this.serverTimeSnapshot = null;
        }
    }

    @Override
    public void onToggle() {
        if (ClientAccess.evernightMinecraft.levelRenderer != null) {
            Setting<BrightnessChoice> brightnessOption = this.brightnessSetting;
            if (brightnessOption.getValue() == AmbienceModule.BrightnessChoice.SCREEN) {
                LevelRenderer levelRenderer = ClientAccess.evernightMinecraft.levelRenderer;
                levelRenderer.allChanged();
            }
        }
    }

    @Override
    public void onDisable() {
        this.motionBlurController.reset();
        if (!this.isWorldUnavailable()) {
            LocalPlayer effectPlayer = ClientAccess.evernightMinecraft.player;
            Holder<MobEffect> nightVision = MobEffects.NIGHT_VISION;
            effectPlayer.removeEffect(nightVision);
        }
        if (this.serverTimeSnapshot != null && ClientAccess.evernightMinecraft.level != null) {
            ClientAccess.evernightMinecraft.level.setTimeFromServer(
                    this.serverTimeSnapshot.gameTime(), this.serverTimeSnapshot.dayTime(), true);
        }
        Options options = ClientAccess.evernightMinecraft.options;
        OptionInstance<Double> gammaOption = options.gamma();
        double gammaToRestore = this.savedGamma;
        GameOptionsOverrides.forceSetOptionValue(gammaOption, gammaToRestore);
    }

    public void updateServerTimeSnapshot(long gameTime, long dayTime) {
        this.serverTimeSnapshot = new ServerTimeSnapshot(gameTime, dayTime);
    }

    public long getWorldTime() {
        if (this.syncSetting.getValue()) {
            LocalTime localTime = LocalTime.now(Clock.systemDefaultZone());
            return clockTicks(localTime.getHour() + localTime.getMinute() / 60.0F);
        }
        return clockTicks(this.timeSetting.getValue());
    }

    /**
     * Converts a clock hour into world ticks. Minecraft starts the day at 06:00, so real-world
     * midnight is {@link #MIDNIGHT_TICKS}; the hour always comes from the user's own clock or the
     * configured value, never from a fixed time zone.
     */
    private static long clockTicks(float hour) {
        return (long) (hour * 1000.0F) + MIDNIGHT_TICKS;
    }

    public RenderTarget getDepthRenderTarget() {
        return this.depthRenderTarget;
    }

    public boolean isWeatherOverrideSuppressed() {
        return this.weatherOverrideSuppressed;
    }

    @EventHandler
    private void onLocalPlayerTickEvent(LocalPlayerTickEvent event) {
        if (this.isWorldUnavailable()) {
            return;
        }
        Setting<Boolean> worldTimeOption = this.worldTimeSetting;
        if (worldTimeOption.getValue()) {
            long worldTime = this.getWorldTime();
            DimensionTypeAccessor dimensionType = (DimensionTypeAccessor) (Object) ClientAccess.evernightMinecraft.level.dimensionType();
            ClientAccess.evernightMinecraft.level.setTimeFromServer(worldTime, worldTime, false);
            if (dimensionType != null) {
                dimensionType.evernight$setFixedTime(false);
            }
        }
        Setting<BrightnessChoice> gammaBrightnessOption = this.brightnessSetting;
        if (gammaBrightnessOption.getValue() == AmbienceModule.BrightnessChoice.GAMMA) {
            Options options = ClientAccess.evernightMinecraft.options;
            OptionInstance<Double> gammaOption = options.gamma();
            GameOptionsOverrides.forceSetOptionValue(gammaOption, 1000.0D);
        } else {
            Setting<BrightnessChoice> potionBrightnessOption = this.brightnessSetting;
            if (potionBrightnessOption.getValue() == AmbienceModule.BrightnessChoice.POTION) {
                LocalPlayer playerToCheck = ClientAccess.evernightMinecraft.player;
                Holder<MobEffect> effectToCheck = MobEffects.NIGHT_VISION;
                if (!playerToCheck.hasEffect(effectToCheck)) {
                    LocalPlayer effectPlayerCapture = ClientAccess.evernightMinecraft.player;
                    MobEffectInstance nightVisionEffect = new MobEffectInstance(
                            MobEffects.NIGHT_VISION, -1, getNightVisionAmplifier());
                    effectPlayerCapture.addEffect(nightVisionEffect);
                }
            }
        }
    }

    @EventHandler(priority = 10)
    public void onBeforeDepthClear(WorldRenderEvent.BeforeDepthClear event) {
        Setting<Boolean> depthOption = this.fieldDepthSetting;
        if (depthOption.getValue()) {
            this.depthRenderTarget = ClientAccess.evernightMinecraft.getMainRenderTarget();
            RenderUtils renderUtils = RenderUtils.INSTANCE;
            renderUtils.fillRect(event.getPoseStack(), 0.0F, 0.0F, 0.0F, 0.0F, -1);
            ShaderRegistry registry = ClientContext.shaderRegistry;
            String shaderName = "dof";
            ShaderPass depthPass = registry.getPass(shaderName);
            Runnable depthDraw = () -> {
            };
            depthPass.render(depthDraw);
        }
        this.motionBlurController.render(this);
    }

    public Object withWeatherOverrideSuppressed(Supplier<?> supplier) {
        this.weatherOverrideSuppressed = true;
        Object result = supplier.get();
        this.weatherOverrideSuppressed = false;
        return result;
    }

    public enum BrightnessChoice implements NamedEntry {
        SCREEN("Screen"),
        GAMMA("Gamma"),
        POTION("Potion"),
        NONE("None");
        private final String displayName;

        BrightnessChoice(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String getName() {
            return this.displayName;
        }

        public boolean supportsOcclusion() {
            return this == NONE || this == POTION;
        }
    }

    public enum WeatherChoice implements NamedEntry {
        VANILLA("Vanilla", null),
        CLEAR("Clear", Precipitation.NONE),
        SNOW("Snow", Precipitation.SNOW),
        RAIN("Rain", Precipitation.RAIN);
        private final String displayName;
        private final Precipitation precipitation;

        WeatherChoice(String displayName, Precipitation precipitation) {
            this.displayName = displayName;
            this.precipitation = precipitation;
        }

        public Precipitation getPrecipitation() {
            return this.precipitation;
        }

        public boolean supportsPrecipitation() {
            return this.getPrecipitation() != null && this.getPrecipitation() != Precipitation.NONE;
        }

        @Override
        public String getName() {
            return this.displayName;
        }
    }

    private record ServerTimeSnapshot(long gameTime, long dayTime) {
    }

    public enum MotionBlurQuality implements NamedEntry {
        /** Cheapest: blends with the previous output, no per-pixel reprojection. */
        LOW("Low", new MotionBlurPipeline.Tuning(MotionBlurPipeline.Mode.FRAME_BLEND, 1, 1, 1.0F)),
        /** Adaptive reprojection: tap count follows the streak length, capped low. */
        MEDIUM("Medium", new MotionBlurPipeline.Tuning(MotionBlurPipeline.Mode.ADAPTIVE_REPROJECTION, 4, 12, 2.5F)),
        /** Fixed high tap count for the smoothest reprojected streaks. */
        HIGH("High", new MotionBlurPipeline.Tuning(MotionBlurPipeline.Mode.REPROJECTION, 32, 32, 1.0F));

        private final String displayName;
        private final MotionBlurPipeline.Tuning tuning;

        MotionBlurQuality(String displayName, MotionBlurPipeline.Tuning tuning) {
            this.displayName = displayName;
            this.tuning = tuning;
        }

        public MotionBlurPipeline.Tuning getTuning() {
            return this.tuning;
        }

        @Override
        public String getName() {
            return this.displayName;
        }
    }
}
