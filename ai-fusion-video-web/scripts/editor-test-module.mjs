import { readFile } from "node:fs/promises"
import ts from "typescript"

export async function editorModuleUrl(name, imports = {}) {
  const source = await readFile(new URL(`../lib/editor/${name}.ts`, import.meta.url), "utf8")
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2020 },
  })
  let code = outputText
  for (const [path, url] of Object.entries(imports)) {
    code = code.replace(JSON.stringify(path), JSON.stringify(url))
  }
  return "data:text/javascript;base64," + Buffer.from(code).toString("base64")
}

export async function editorModule(name, imports) {
  return import(await editorModuleUrl(name, imports))
}
