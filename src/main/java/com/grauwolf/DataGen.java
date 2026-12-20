package com.grauwolf;

import net.minecraft.data.recipes.RecipeCategory;
import net.minecraft.data.recipes.RecipeOutput;
import net.minecraft.data.recipes.RecipeProvider;
import net.minecraft.data.recipes.ShapelessRecipeBuilder;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.model.generators.ItemModelProvider;
import net.neoforged.neoforge.data.event.GatherDataEvent;

/** gradlew runData でステッカーのレシピとアイテムモデルを src/generated/resources に書き出す。 */
@EventBusSubscriber(modid = Grauwolf.MODID)
public final class DataGen {
    @SubscribeEvent
    static void gather(GatherDataEvent event) {
        var output = event.getGenerator().getPackOutput();
        event.getGenerator().addProvider(event.includeServer(), new RecipeProvider(output, event.getLookupProvider()) {
            @Override
            protected void buildRecipes(RecipeOutput recipes) {
                ShapelessRecipeBuilder.shapeless(RecipeCategory.MISC, Grauwolf.part("fuel_cell"))
                        .requires(Items.IRON_INGOT).requires(Items.COAL, 2).requires(Items.REDSTONE)
                        .unlockedBy("has_iron", has(Items.IRON_INGOT)).save(recipes);
                ShapelessRecipeBuilder.shapeless(RecipeCategory.MISC, Grauwolf.part("repair_kit"))
                        .requires(Items.IRON_INGOT, 3).requires(Items.REDSTONE)
                        .unlockedBy("has_iron", has(Items.IRON_INGOT)).save(recipes);
                for (Stickers s : Stickers.values()) {
                    var recipe = ShapelessRecipeBuilder.shapeless(RecipeCategory.DECORATIONS, Grauwolf.STICKERS.get(s).get())
                            .requires(Items.PAPER).requires(Items.SLIME_BALL);
                    s.dyes.forEach(dye -> recipe.requires(DyeItem.byColor(dye)));
                    recipe.unlockedBy("has_slime_ball", has(Items.SLIME_BALL)).save(recipes);
                }
            }
        });
        event.getGenerator().addProvider(event.includeClient(),
                new ItemModelProvider(output, Grauwolf.MODID, event.getExistingFileHelper()) {
                    @Override
                    protected void registerModels() {
                        for (Stickers s : Stickers.values()) basicItem(Grauwolf.STICKERS.get(s).get());
                        Grauwolf.PARTS.forEach(part -> basicItem(part.get()));
                    }
                });
    }
}
