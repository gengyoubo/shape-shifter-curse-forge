package net.onixary.shapeShifterCurseForge.registry;

import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraftforge.common.brewing.BrewingRecipe;
import net.minecraftforge.common.brewing.BrewingRecipeRegistry;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import net.onixary.shapeShifterCurseForge.ShapeShifterCurseForge;
import net.onixary.shapeShifterCurseForge.power.TransformativeEffectService;

import java.util.List;

/** Forge registration and brewing paths corresponding to Fabric RegCustomPotions. */
public final class ModPotions {
    public static final DeferredRegister<Potion> POTIONS = DeferredRegister.create(
            ForgeRegistries.POTIONS, ShapeShifterCurseForge.RESOURCE_NAMESPACE);

    public static final RegistryObject<Potion> MOONDUST = POTIONS.register("moondust_potion", Potion::new);
    public static final RegistryObject<Potion> TO_BAT = transformativePotion("to_bat_0_potion", ModEffects.TO_BAT);
    public static final RegistryObject<Potion> TO_AXOLOTL = transformativePotion("to_axolotl_0_potion", ModEffects.TO_AXOLOTL);
    public static final RegistryObject<Potion> TO_OCELOT = transformativePotion("to_ocelot_0_potion", ModEffects.TO_OCELOT);
    public static final RegistryObject<Potion> TO_FAMILIAR_FOX = transformativePotion("to_familiar_fox_0_potion", ModEffects.TO_FAMILIAR_FOX);
    public static final RegistryObject<Potion> TO_SNOW_FOX = transformativePotion("to_snow_fox_0_potion", ModEffects.TO_SNOW_FOX);
    public static final RegistryObject<Potion> TO_ANUBIS_WOLF = transformativePotion("to_anubis_wolf_0_potion", ModEffects.TO_ANUBIS_WOLF);
    public static final RegistryObject<Potion> TO_SPIDER = transformativePotion("to_spider_0_potion", ModEffects.TO_SPIDER);
    public static final RegistryObject<Potion> TO_SIKA_DEER = transformativePotion("to_sika_deer_0_potion", ModEffects.TO_SIKA_DEER);
    public static final RegistryObject<Potion> TO_ALLAY = transformativePotion("to_allay_sp_potion", ModEffects.TO_ALLAY);
    public static final RegistryObject<Potion> TO_FERAL_CAT = transformativePotion("to_feral_cat_sp_potion", ModEffects.TO_FERAL_CAT);
    public static final RegistryObject<Potion> FEED = effectPotion("feed_potion", ModEffects.FEED);

    private static RegistryObject<Potion> effectPotion(String id, RegistryObject<net.minecraft.world.effect.MobEffect> effect) {
        return POTIONS.register(id, () -> new Potion(new MobEffectInstance(effect.get(), 3600)));
    }

    private static RegistryObject<Potion> transformativePotion(String id, RegistryObject<net.minecraft.world.effect.MobEffect> effect) {
        return POTIONS.register(id, () -> new Potion(new MobEffectInstance(
                effect.get(), TransformativeEffectService.DEFAULT_DURATION)));
    }

    public static void registerBrewing() {
        add(Potions.AWKWARD, ModItems.MOONDUST_MATRIX.get(), MOONDUST.get());
        add(MOONDUST.get(), Items.POINTED_DRIPSTONE, TO_BAT.get());
        add(MOONDUST.get(), Items.BIG_DRIPLEAF, TO_AXOLOTL.get());
        add(MOONDUST.get(), Items.CHICKEN, TO_OCELOT.get());
        add(MOONDUST.get(), ModItems.ECTOPLASM_RAG.get(), TO_ANUBIS_WOLF.get());
        add(MOONDUST.get(), ModItems.SILK_DEW.get(), TO_SPIDER.get());
        add(MOONDUST.get(), Items.GRASS, TO_SIKA_DEER.get());
        add(TO_FAMILIAR_FOX.get(), Items.GOLD_NUGGET, TO_SNOW_FOX.get());
        add(MOONDUST.get(), Items.AMETHYST_SHARD, TO_ALLAY.get());
        add(MOONDUST.get(), Items.COD_BUCKET, TO_FERAL_CAT.get());
    }

    private static void add(Potion input, net.minecraft.world.item.Item ingredient, Potion output) {
        // Like vanilla potion mixes, the brew keeps its container (drinkable, splash or lingering).
        for (var container : List.of(Items.POTION, Items.SPLASH_POTION, Items.LINGERING_POTION)) {
            BrewingRecipeRegistry.addRecipe(new PotionMixRecipe(
                    PotionUtils.setPotion(new ItemStack(container), input), input,
                    Ingredient.of(ingredient), PotionUtils.setPotion(new ItemStack(container), output)));
        }
    }

    /** Ingredient.of(stack) ignores NBT, so the base potion has to be compared separately. */
    private static final class PotionMixRecipe extends BrewingRecipe {
        private final Potion inputPotion;

        private PotionMixRecipe(ItemStack input, Potion inputPotion, Ingredient ingredient, ItemStack output) {
            super(Ingredient.of(input), ingredient, output);
            this.inputPotion = inputPotion;
        }

        @Override
        public boolean isInput(ItemStack stack) {
            return super.isInput(stack) && PotionUtils.getPotion(stack) == inputPotion;
        }
    }

    private ModPotions() {}
}
