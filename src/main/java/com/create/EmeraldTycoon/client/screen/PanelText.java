package com.create.EmeraldTycoon.client.screen;

import net.minecraft.client.gui.Font;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.resources.ResourceLocation;

import java.util.Locale;

/** Colours and small text helpers shared by the Management screen panels. */
final class PanelText {
    static final int BG = 0xFF1B1F24;
    static final int BORDER = 0xFF3A424D;
    static final int TEXT = 0xF0F4F8;
    static final int ACCENT = 0x5CE69A;
    static final int MUTED = 0x9AA5B1;
    static final int WARN = 0xF59E0B;
    static final int BAD = 0xE5584F;

    private PanelText() {}

    /** Fill and outline calls need an alpha channel; drawString does not. */
    static int opaque(int rgb) {
        return 0xFF000000 | rgb;
    }

    static String fit(Font font, String raw, int maxWidth) {
        if (font.width(raw) <= maxWidth) {
            return raw;
        }
        int avail = Math.max(0, maxWidth - font.width("..."));
        return font.plainSubstrByWidth(raw, avail) + "...";
    }

    static String professionLabel(ResourceLocation id) {
        if (id.getPath().equals("none")) {
            return "Unemployed";
        }
        String key = id.getNamespace().equals("minecraft")
                ? "entity.minecraft.villager." + id.getPath()
                : "entity.minecraft.villager." + id.getNamespace() + "." + id.getPath();
        if (I18n.exists(key)) {
            return I18n.get(key);
        }
        String path = id.getPath().replace('_', ' ');
        return path.isEmpty() ? "Villager" : path.substring(0, 1).toUpperCase(Locale.ROOT) + path.substring(1);
    }
}
