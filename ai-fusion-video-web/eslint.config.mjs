import { defineConfig, globalIgnores } from "eslint/config";
import nextVitals from "eslint-config-next/core-web-vitals";
import nextTs from "eslint-config-next/typescript";

const eslintConfig = defineConfig([
  ...nextVitals,
  ...nextTs,
  // 共享 UI 由组件源维护。SafeImage 依赖原生图片事件切换占位内容。
  {
    files: ["components/ui/safe-image.tsx"],
    rules: { "@next/next/no-img-element": "off" },
  },
  // 上游登录组件遗留的单个未用导入。若重新启用该 Hook，要求同步清除此例外。
  {
    files: ["components/ui/sign-in-flow.tsx"],
    rules: {
      "@typescript-eslint/no-unused-vars": ["error", { varsIgnorePattern: "^useEffect$", reportUsedIgnorePattern: true }],
    },
  },
  // Override default ignores of eslint-config-next.
  globalIgnores([
    // Default ignores of eslint-config-next:
    ".next/**",
    "out/**",
    "build/**",
    "next-env.d.ts",
  ]),
]);

export default eslintConfig;
