/* ISC, Copyright 2017-2018 nx-hbmenu Authors. See LICENSE.md. */
else if (menu->nEntries > 0)
    {
        int move = 0;

        if (down & HidNpadButton_AnyLeft) move--;
        if (down & HidNpadButton_AnyRight) move++;
        if (down & (HidNpadButton_AnyDown | HidNpadButton_ZL)) move-=entries_count;
        if (down & (HidNpadButton_AnyUp | HidNpadButton_ZR)) move+=entries_count;

        int newEntry = menu->curEntry + move;
        if (newEntry < 0) newEntry = 0;
        if (newEntry >= menu->nEntries) newEntry = menu->nEntries-1;
        menu->curEntry = newEntry;
    }
