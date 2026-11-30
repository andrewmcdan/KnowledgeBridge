import { createContext } from "react";
import type { DisplayTheme } from "./displayPreferences";

export interface DisplayPreferencesContextValue {
    theme: DisplayTheme;
    setTheme: (theme: DisplayTheme) => void;
}

export const displayPreferencesContext = createContext<DisplayPreferencesContextValue | null>(null);
