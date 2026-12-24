package com.create.EmeraldTycoon.registry;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.menu.DenominationsMenu;
import com.create.EmeraldTycoon.menu.DiplomacyMenu;
import com.create.EmeraldTycoon.menu.ExportBlockMenu;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import com.create.EmeraldTycoon.menu.ImportBlockMenu;
import com.create.EmeraldTycoon.menu.ManagementMenu;
import com.create.EmeraldTycoon.menu.ProjectMenu;
import com.create.EmeraldTycoon.menu.VillagerMenu;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModMenuTypes {
    public static final DeferredRegister<MenuType<?>> MENU_TYPES =
            DeferredRegister.create(Registries.MENU, EmeraldTycoonMain.MODID);

    public static final DeferredHolder<MenuType<?>, MenuType<DenominationsMenu>> DENOMINATIONS_MENU =
            MENU_TYPES.register("denominations_menu",
                    () -> IMenuTypeExtension.create(DenominationsMenu::new));
    
    public static final DeferredHolder<MenuType<?>, MenuType<GeneralMarketMenu>> GENERAL_MARKET_MENU =
            MENU_TYPES.register("general_market_menu",
                    () -> IMenuTypeExtension.create(GeneralMarketMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<ImportBlockMenu>> IMPORT_BLOCK_MENU =
            MENU_TYPES.register("import_block_menu",
                    () -> IMenuTypeExtension.create(ImportBlockMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<ExportBlockMenu>> EXPORT_BLOCK_MENU =
            MENU_TYPES.register("export_block_menu",
                    () -> IMenuTypeExtension.create(ExportBlockMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<ManagementMenu>> MANAGEMENT_MENU =
            MENU_TYPES.register("management_menu",
                    () -> IMenuTypeExtension.create(ManagementMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<DiplomacyMenu>> DIPLOMACY_MENU =
            MENU_TYPES.register("diplomacy_menu",
                    () -> IMenuTypeExtension.create(DiplomacyMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<ProjectMenu>> PROJECT_MENU =
            MENU_TYPES.register("project_menu",
                    () -> IMenuTypeExtension.create(ProjectMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<VillagerMenu>> VILLAGER_MENU =
            MENU_TYPES.register("villager_menu",
                    () -> IMenuTypeExtension.create(VillagerMenu::new));

    private ModMenuTypes() {}

    public static void register(IEventBus modEventBus) {
        MENU_TYPES.register(modEventBus);
    }
}