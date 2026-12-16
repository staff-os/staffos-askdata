import ts from "typescript-eslint";
import vue from "eslint-plugin-vue";
export default [
  {
    ignores: [
      "dist/**",
      "node_modules/**",
      "test-results/**",
      "playwright-report/**",
    ],
  },
  ...ts.configs.recommended,
  ...vue.configs["flat/essential"],
  { files: ["src/**/*.ts", "src/**/*.vue"], rules: { "no-alert": "error" } },
  {
    files: ["**/*.vue"],
    languageOptions: { parserOptions: { parser: ts.parser } },
    rules: { "vue/multi-word-component-names": "off" },
  },
];
