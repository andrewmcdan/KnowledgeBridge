import { useEffect, useMemo, useState, type ReactNode } from "react";
import { DISPLAY_THEME_STORAGE_KEY, readDisplayTheme, type DisplayTheme } from "./displayPreferences";
import { displayPreferencesContext } from "./preferencesContext";

export function DisplayPreferencesProvider({ children }: { children: ReactNode }) {
    const [theme, setTheme] = useState<DisplayTheme>(() => readDisplayTheme(window.localStorage));

    useEffect(() => {
        document.documentElement.dataset.theme = theme;
        window.localStorage.setItem(DISPLAY_THEME_STORAGE_KEY, theme);
    }, [theme]);

    const value = useMemo(() => ({ theme, setTheme }), [theme]);

    return <displayPreferencesContext.Provider value={value}>{children}</displayPreferencesContext.Provider>;
}
