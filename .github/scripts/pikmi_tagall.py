#!/usr/bin/env python3
"""Тегалка с включением по чатам: копирует Java-файлы и встраивает пункты меню группы.

Логика — на Rust (tagall_rust), библиотеку собирает tagall_rust/build.sh.
Запускать после pikmi_settings.py. Идемпотентен.
"""
import shutil
import sys
from pathlib import Path

sys.dont_write_bytecode = True
from pikmi_settings import J, patch

SRC = Path(__file__).resolve().parent / "tagall_java"


def main():
    for name, folder in (("PikmiTagNative", "messenger"), ("PikmiTagAll", "messenger"), ("PikmiTagActivity", "ui")):
        shutil.copyfile(SRC / (name + ".java"), J / folder / (name + ".java"))

    # пункт "Тегалка" в меню группы
    chat = J / "ui/ChatActivity.java"
    patch(chat,
          "            if (!isTopic && !ChatObject.isMonoForum(currentChat)) {\n                clearHistoryItem = ",
          "            if (currentChat != null && (!ChatObject.isChannel(currentChat) || currentChat.megagroup) && !ChatObject.isMonoForum(currentChat)) { // PG_TAGALL_MENU\n"
          "                headerItem.lazilyAddSubItem(9101, R.drawable.msg_mention, \"Тегалка\");\n"
          "                headerItem.lazilyAddSubItem(9102, R.drawable.msg_settings_old, \"Настройки тегалки\");\n"
          "            }\n"
          "            if (!isTopic && !ChatObject.isMonoForum(currentChat)) {\n                clearHistoryItem = ",
          marker="PG_TAGALL_MENU")
    patch(chat,
          "                } else if (id == chat_enc_timer) {\n",
          "                } else if (id == 9101 || id == 9102) { // PG_TAGALL_OPEN\n"
          "                    presentFragment(new PikmiTagActivity(getDialogId(), getThreadMessage() == null ? 0 : getThreadMessage().getId(), id == 9102));\n"
          "                } else if (id == chat_enc_timer) {\n",
          marker="PG_TAGALL_OPEN")

    print("Готово: тегалка добавлена")


if __name__ == "__main__":
    main()
