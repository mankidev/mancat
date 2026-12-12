package androidx.core.os;

import android.content.res.Configuration;

public final class ConfigurationCompat {

    private ConfigurationCompat() {
    }

    public static LocaleListCompat getLocales(Configuration configuration) {
        return new LocaleListCompat(configuration.getLocales());
    }
}
