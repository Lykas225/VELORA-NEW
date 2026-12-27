package org.telegram.ui.Velora;

import android.content.Context;

/**
 * VELORA / каркас. Побочные эффекты после смены настроек VELORA.
 *
 * Все «дёргания» Telegram-ядра собраны в одном месте, чтобы точки встраивания
 * не расползались по десятку классов. Конкретные вызовы нужно подставить
 * по вашей ветке (список мест — в VELORA_INTEGRATION.md):
 *
 *   1) тема: перечитать палитру и перерисовать экраны (Theme.reloadTheme() и т.п.);
 *   2) панель вкладок: пересобрать DialogsActivity при FOLDERS_AT_BOTTOM;
 *   3) уведомления: NotificationsController при QUIET_HOURS / COMPACT_NOTIFICATIONS;
 *   4) поле ввода: ChatActivityEnterView при QUICK_REPLIES.
 *
 * Пока здесь только общее оповещение интерфейса — его можно оставить как есть,
 * даже если Telegram в вашей ветке называет метод иначе.
 */
public final class VeloraApplier {

    private VeloraApplier() {
    }

    /** Вызывать после любого изменения настроек VELORA и после применения сценария. */
    public static void apply(Context context) {
        // 1. Тема и палитра (акцент VELORA) — см. пункт 1 в VELORA_INTEGRATION.md.
        // VeloraTheme.applyAccent(context);

        // 2. Широковещательное оповещение UI Telegram о том, что данные изменились.
        //    Если в вашей ветке метод называется иначе — замените строку ниже.
        org.telegram.messenger.NotificationCenter.getGlobalInstance()
                .postNotificationName(org.telegram.messenger.NotificationCenter.updateInterfaces, 0);
    }
}
