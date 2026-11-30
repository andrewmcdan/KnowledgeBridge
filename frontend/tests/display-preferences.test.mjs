import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { runInNewContext } from "node:vm";
import ts from "typescript";

const source = readFileSync(new URL("../src/features/preferences/displayPreferences.ts", import.meta.url), "utf8");
const { outputText } = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.CommonJS } });
const module = { exports: {} };
runInNewContext(outputText, { module, exports: module.exports });
const { DISPLAY_THEME_STORAGE_KEY, readDisplayTheme } = module.exports;

test("defaults to light mode and accepts only the persisted dark mode value", () => {
    assert.equal(readDisplayTheme(undefined), "light");
    assert.equal(readDisplayTheme({ getItem: () => null }), "light");
    assert.equal(readDisplayTheme({ getItem: (key) => (key === DISPLAY_THEME_STORAGE_KEY ? "dark" : null) }), "dark");
    assert.equal(readDisplayTheme({ getItem: () => "system" }), "light");
});
