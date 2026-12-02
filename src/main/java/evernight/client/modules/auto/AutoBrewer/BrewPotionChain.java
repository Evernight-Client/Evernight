package evernight.client.modules.auto.AutoBrewer;

import evernight.client.settings.core.NamedEntry;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure data layer of the automatic brewer: potion families, variants, brew steps, required
 * ingredients and potion checks.
 *
 * <p>Only the turtle master and strength families are supported. The variant is either base (no extra
 * ingredient), strong (glowstone dust) or long (redstone). A batch may optionally be brewed into splash
 * potions, which adds a final gunpowder step. Fuel is not part of this layer: blaze powder is expected
 * to be pushed into the brewing stand by a hopper, so it only appears here as the strength family
 * ingredient.
 *
 * <p>Vanilla recipes covered here:
 * <ul>
 *     <li>water bottle -> nether wart -> awkward potion;</li>
 *     <li>awkward -> blaze powder -> strength, awkward -> turtle helmet -> turtle master;</li>
 *     <li>strength / turtle master -> glowstone dust -> strong variant, -> redstone -> long variant;</li>
 *     <li>any potion -> gunpowder -> splash potion.</li>
 * </ul>
 */
public final class BrewPotionChain {
    /** Potion slots in a brewing stand, so every batch produces three potions. */
    public static final int BOTTLES_PER_BATCH = 3;

    /** Vanilla brewing time in ticks. */
    public static final int TICKS_PER_BREW = 400;

    /** Item frame markers that point at a material container. */
    public static final List<Item> MATERIAL_MARKERS = List.of(
            Items.NETHER_WART,
            Items.BLAZE_POWDER,
            Items.GLOWSTONE_DUST,
            Items.REDSTONE,
            Items.TURTLE_HELMET,
            Items.GUNPOWDER
    );

    private BrewPotionChain() {
    }

    /** Supported potion families. */
    public enum Family implements NamedEntry {
        TURTLE_MASTER("TurtleMaster"),
        STRENGTH("Strength");

        private final String name;

        Family(String name) {
            this.name = name;
        }

        @Override
        public String getName() {
            return this.name;
        }
    }

    /** Potion variants. */
    public enum Variant implements NamedEntry {
        BASE("Base"),
        STRONG("Strong"),
        LONG("Long");

        private final String name;

        Variant(String name) {
            this.name = name;
        }

        @Override
        public String getName() {
            return this.name;
        }
    }

    /** One batch: a family plus a variant. */
    public record Batch(Family family, Variant variant) {
    }

    /** @return the ingredient that turns an awkward potion into the given family */
    public static Item baseIngredient(Family family) {
        return switch (family) {
            case TURTLE_MASTER -> Items.TURTLE_HELMET;
            case STRENGTH -> Items.BLAZE_POWDER;
        };
    }

    /** @return the variant ingredient, or {@code null} for the base variant */
    public static Item variantIngredient(Variant variant) {
        return switch (variant) {
            case BASE -> null;
            case STRONG -> Items.GLOWSTONE_DUST;
            case LONG -> Items.REDSTONE;
        };
    }

    /**
     * Steps of one batch in brewing order: nether wart, family ingredient, variant ingredient when the
     * variant needs one, and gunpowder for splash batches.
     */
    public static List<Item> steps(Batch batch, boolean splash) {
        List<Item> steps = new ArrayList<>(4);
        steps.add(Items.NETHER_WART);
        steps.add(baseIngredient(batch.family()));
        Item variant = variantIngredient(batch.variant());
        if (variant != null) {
            steps.add(variant);
        }
        if (splash) {
            steps.add(Items.GUNPOWDER);
        }
        return steps;
    }

    /** @return the potion a batch produces before the optional splash step */
    public static Holder<Potion> potion(Family family, Variant variant) {
        return switch (family) {
            case TURTLE_MASTER -> switch (variant) {
                case BASE -> Potions.TURTLE_MASTER;
                case STRONG -> Potions.STRONG_TURTLE_MASTER;
                case LONG -> Potions.LONG_TURTLE_MASTER;
            };
            case STRENGTH -> switch (variant) {
                case BASE -> Potions.STRENGTH;
                case STRONG -> Potions.STRONG_STRENGTH;
                case LONG -> Potions.LONG_STRENGTH;
            };
        };
    }

    /** @return whether the stack is a regular potion item, not a splash or lingering one */
    public static boolean isPotion(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.is(Items.POTION);
    }

    private static PotionContents contents(ItemStack stack) {
        return stack.get(DataComponents.POTION_CONTENTS);
    }

    /** @return whether the stack is a regular water bottle */
    public static boolean isWaterBottle(ItemStack stack) {
        if (!isPotion(stack)) {
            return false;
        }
        PotionContents contents = contents(stack);
        return contents != null && contents.is(Potions.WATER);
    }

    /** @return whether the stack is an awkward potion, the intermediate product of nether wart */
    public static boolean isAwkward(ItemStack stack) {
        if (!isPotion(stack)) {
            return false;
        }
        PotionContents contents = contents(stack);
        return contents != null && contents.is(Potions.AWKWARD);
    }

    /** @return whether the stack is the regular (non splash) potion of the given batch */
    public static boolean isNormalPotionOf(ItemStack stack, Family family, Variant variant) {
        if (!isPotion(stack)) {
            return false;
        }
        PotionContents contents = contents(stack);
        return contents != null && contents.is(potion(family, variant));
    }

    /** @return whether the stack is the splash potion of the given batch */
    public static boolean isSplashPotionOf(ItemStack stack, Family family, Variant variant) {
        if (stack == null || stack.isEmpty() || !stack.is(Items.SPLASH_POTION)) {
            return false;
        }
        PotionContents contents = contents(stack);
        return contents != null && contents.is(potion(family, variant));
    }

    /** @return whether the stack is the final product of the batch, splash or regular */
    public static boolean isTargetPotion(ItemStack stack, Family family, Variant variant, boolean splash) {
        return splash
                ? isSplashPotionOf(stack, family, variant)
                : isNormalPotionOf(stack, family, variant);
    }

    /** @return whether the stack is any variant of the family with a matching item type */
    public static boolean isFamilyPotion(ItemStack stack, Family family, boolean splash) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (splash ? !stack.is(Items.SPLASH_POTION) : !stack.is(Items.POTION)) {
            return false;
        }
        PotionContents contents = contents(stack);
        if (contents == null) {
            return false;
        }
        for (Variant variant : Variant.values()) {
            if (contents.is(potion(family, variant))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Ingredients of one batch, water bottles excluded (they are counted separately through
     * {@link #BOTTLES_PER_BATCH}). Blaze powder only appears as the strength family ingredient because
     * fuel is handled by the hopper, not by this module.
     */
    public static Map<Item, Integer> requirements(Batch batch, boolean splash) {
        Map<Item, Integer> requirements = new LinkedHashMap<>();
        requirements.put(Items.NETHER_WART, 1);
        if (batch.family() == Family.STRENGTH) {
            requirements.put(Items.BLAZE_POWDER, 1);
        }
        if (batch.family() == Family.TURTLE_MASTER) {
            requirements.put(Items.TURTLE_HELMET, 1);
        }
        Item variant = variantIngredient(batch.variant());
        if (variant != null) {
            requirements.put(variant, 1);
        }
        if (splash) {
            requirements.put(Items.GUNPOWDER, 1);
        }
        return requirements;
    }
}
