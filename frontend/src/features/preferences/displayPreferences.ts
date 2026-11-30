export type DisplayTheme = "light" | "dark";

export const DISPLAY_THEME_STORAGE_KEY = "knowledgebridge.display-theme";

export function readDisplayTheme(storage: Pick<Storage, "getItem"> | undefined): DisplayTheme {
    return storage?.getItem(DISPLAY_THEME_STORAGE_KEY) === "dark" ? "dark" : "light";
}
