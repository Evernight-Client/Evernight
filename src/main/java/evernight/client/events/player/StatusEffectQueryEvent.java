package evernight.client.events.player;

import net.minecraft.core.Holder;
import net.minecraft.world.effect.MobEffect;
import evernight.client.events.core.CancellableEvent;

public final class StatusEffectQueryEvent extends CancellableEvent {
    private final Holder<MobEffect> effect;

    public StatusEffectQueryEvent(Holder<MobEffect> effect) {
        this.effect = effect;
    }

    public Holder<MobEffect> getEffect() {
        return this.effect;
    }
}
