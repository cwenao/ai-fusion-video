import { readFileSync } from "node:fs"
import { restore } from "./restore-archive.mjs"

const { FUSION_EDITOR_ARCHIVE, FUSION_EDITOR_RELEASE_SHA256, FUSION_EDITOR_TRUST_FILE, FUSION_EDITOR_RESTORE } = process.env
const policy = JSON.parse(readFileSync(FUSION_EDITOR_TRUST_FILE))
console.log(JSON.stringify(restore(FUSION_EDITOR_ARCHIVE, FUSION_EDITOR_RELEASE_SHA256, policy, FUSION_EDITOR_RESTORE)))
