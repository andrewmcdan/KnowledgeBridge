import { useContext } from "react";
import { displayPreferencesContext } from "./preferencesContext";

export function useDisplayPreferences() {
    const value = useContext(displayPreferencesContext);
    if (!value) throw new Error("useDisplayPreferences must be used within DisplayPreferencesProvider.");
    return value;
}
