package com.liskovsoft.sharedutils.locale;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.LocaleList;
import android.util.DisplayMetrics;

import java.util.Locale;

/**
 * <a href="https://stackoverflow.com/questions/4985805/set-locale-programmatically">More info</a>
 */
public class LocaleContextWrapper extends ContextWrapper {
    public LocaleContextWrapper(Context base) {
        super(base);
    }

    public static Context wrap(Context context, Locale newLocale) {
        return wrap(context, newLocale, null);
    }
    
    public static Context wrap(Context context, Locale newLocale, DisplayMetrics customMetrics) {
        if (newLocale == null) {
            return context;
        }

        Resources res = context.getResources();

        if (res == null) {
            return context;
        }

        // Pass only what changes: a full Configuration would freeze the startup orientation
        // (and res.getConfiguration() is the live object, so it must not be mutated).
        Configuration configuration = new Configuration();
        configuration.fontScale = 0; // 0 = don't override the font scale

        // Overrides don't stack across createConfigurationContext calls: keep the night mode
        // that an inner wrapper (e.g. the mobile theme setting) may have applied.
        configuration.uiMode = res.getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;

        if (customMetrics != null) {
            configuration.densityDpi = (int) (customMetrics.density * 160); // 160 is the baseline DPI
        }

        configuration.setLocale(newLocale);

        LocaleList localeList = new LocaleList(newLocale);
        LocaleList.setDefault(localeList);
        configuration.setLocales(localeList);

        context = context.createConfigurationContext(configuration);

        return new ContextWrapper(context);
    }

    public static void applySavedLocale(Context context, Locale newLocale, DisplayMetrics customMetrics) {
        if (context == null) {
            return;
        }

        if (newLocale == null) {
            return;
        }

        Resources res = context.getResources();

        if (res == null) {
            return;
        }

        Configuration configuration = res.getConfiguration();

        if (customMetrics != null) {
            configuration.densityDpi = (int) (customMetrics.density * 160); // 160 is the baseline DPI
        }

        configuration.locale = newLocale;
        res.updateConfiguration(configuration, res.getDisplayMetrics());
    }
}
