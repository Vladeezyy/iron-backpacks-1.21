package gr8pefish.ironbackpacks.neoforge;

import gr8pefish.ironbackpacks.IronBackpacks;
import gr8pefish.ironbackpacks.client.ClientEventHandler;
import gr8pefish.ironbackpacks.client.ClientRecipes;
import gr8pefish.ironbackpacks.client.ItemModelProperties;
import gr8pefish.ironbackpacks.client.gui.GuiBackpack;
import gr8pefish.ironbackpacks.container.ContainerBackpack;
import gr8pefish.ironbackpacks.core.RegistrarIronBackpacks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.core.registries.ClientRegistries;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RecipesReceivedEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.registries.RegisterEvent;

/** Registers the common client parts (client/ClientEventHandler, client/ItemModelProperties) with NeoForge's client events. */
@EventBusSubscriber(modid = IronBackpacks.MODID, value = Dist.CLIENT)
public final class IronBackpacksNeoForgeClient {

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        ClientEventHandler.onClientTick(Minecraft.getInstance());
    }

    @SubscribeEvent
    public static void registerKeys(RegisterKeyMappingsEvent event) {
        event.registerCategory(ClientEventHandler.CATEGORY);
        ClientEventHandler.KEY_EQUIP.setKeyConflictContext(KeyConflictContext.IN_GAME);
        ClientEventHandler.KEY_OPEN.setKeyConflictContext(KeyConflictContext.IN_GAME);
        event.register(ClientEventHandler.KEY_EQUIP);
        event.register(ClientEventHandler.KEY_OPEN);
    }

    /** 26.4: screens, item tints and item model properties are entries of client registries. */
    @SubscribeEvent
    public static void register(RegisterEvent event) {
        // fired for every registry, the first ones before the menu type exists
        if (event.getRegistryKey() == ClientRegistries.MENU_SCREEN) {
            event.register(ClientRegistries.MENU_SCREEN, BuiltInRegistries.MENU.getKey(RegistrarIronBackpacks.BACKPACK_MENU.get()),
                    () -> (MenuScreens.ScreenConstructor<ContainerBackpack, GuiBackpack>) GuiBackpack::new);
        }
        event.register(ClientRegistries.ITEM_TINT_SOURCE_TYPE, ItemModelProperties.COLOR_ID, () -> ItemModelProperties.BackpackColor.MAP_CODEC);
        event.register(ClientRegistries.SELECT_ITEM_MODEL_PROPERTY_TYPE, ItemModelProperties.VARIANT_ID, () -> ItemModelProperties.Variant.TYPE);
        event.register(ClientRegistries.SELECT_ITEM_MODEL_PROPERTY_TYPE, ItemModelProperties.UPGRADE_ID, () -> ItemModelProperties.Upgrade.TYPE);
    }

    /** Before JEI, which reloads on this event too, reads them. */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onRecipes(RecipesReceivedEvent event) {
        ClientRecipes.received(event.getRecipeMap().values().stream().map(RecipeHolder::value).toList());
    }

    private IronBackpacksNeoForgeClient() {}
}
