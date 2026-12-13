package org.telegram.messenger;

/** Strings of the CHaGRAM additions: Telegram's server language packs do not have them. */
public class ChagramStrings {
    public static String tr(String ar, String en) {
        return "ar".equals(LocaleController.getInstance().getCurrentLocale().getLanguage()) ? ar : en;
    }
}
