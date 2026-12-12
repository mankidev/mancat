package androidx.core.os;

import android.os.LocaleList;

import java.util.Locale;

public final class LocaleListCompat {

    private final LocaleList list;

    LocaleListCompat(LocaleList list) {
        this.list = list;
    }

    public Locale get(int index) {
        return list.get(index);
    }

    public int size() {
        return list.size();
    }
}
