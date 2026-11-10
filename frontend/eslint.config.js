import js from "@eslint/js";
import vue from "eslint-plugin-vue";
import tseslint from "typescript-eslint";
import globals from "globals";

/**
 * P3 前端 lint 门禁（ESLint 9 flat config）。
 * 规则取舍：
 * - 保留 vue/recommended 的**可访问性与正确性**规则；
 * - 关闭纯排版类规则（缩进/换行/属性每行一个），排版交给编辑器与代码评审；
 * - `@typescript-eslint/no-explicit-any` 为 error（AGENTS §8.1 禁止 any）。
 */
export default tseslint.config(
  { ignores: ["dist/**", "node_modules/**", "coverage/**", "e2e-report/**", "test-results/**", "playwright-report/**", "run-artifacts/**"] },
  js.configs.recommended,
  ...tseslint.configs.recommended,
  ...vue.configs["flat/recommended"],
  {
    files: ["**/*.vue"],
    languageOptions: {
      parserOptions: {
        parser: tseslint.parser,
        extraFileExtensions: [".vue"]
      }
    }
  },
  {
    files: ["src/**/*.{ts,vue}"],
    languageOptions: {
      globals: { ...globals.browser }
    },
    rules: {
      "@typescript-eslint/no-explicit-any": "error",
      "@typescript-eslint/no-unused-vars": ["error", { argsIgnorePattern: "^_", varsIgnorePattern: "^_" }],
      "vue/multi-word-component-names": "off",
      "vue/max-attributes-per-line": "off",
      "vue/singleline-html-element-content-newline": "off",
      "vue/html-indent": "off",
      "vue/html-self-closing": "off",
      "vue/attributes-order": "off",
      "vue/first-attribute-linebreak": "off",
      "vue/html-closing-bracket-newline": "off",
      "no-console": ["warn", { allow: ["warn", "error"] }]
    }
  },
  {
    files: ["tests/**/*.ts", "e2e/**/*.ts", "scripts/**/*.mjs", "*.config.ts", "eslint.config.js"],
    languageOptions: {
      globals: { ...globals.node, ...globals.browser }
    },
    rules: {
      "@typescript-eslint/no-explicit-any": "error"
    }
  }
);
