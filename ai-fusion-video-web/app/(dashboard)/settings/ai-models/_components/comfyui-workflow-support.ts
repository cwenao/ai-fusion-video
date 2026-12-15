import type {
  ComfyUiInputBinding,
  ComfyUiInputBindings,
  ComfyUiOutputBinding,
  ComfyUiWorkflowModelType,
} from "@/lib/api/comfyui-workflow";

export interface ComfyUiNodeOption {
  id: string;
  classType: string;
  title?: string;
  inputNames: string[];
}

export interface FlatComfyUiInputBinding extends ComfyUiInputBinding {
  businessField: string;
}

export const COMFYUI_COMMON_INPUTS = [
  "prompt",
  "negativePrompt",
  "seed",
  "count",
] as const;
export const COMFYUI_IMAGE_INPUTS = [
  "width",
  "height",
  "aspectRatio",
  "megapixels",
  "resolutionMultiple",
  "referenceImages",
] as const;
export const COMFYUI_VIDEO_INPUTS = [
  "width",
  "height",
  "aspectRatio",
  "megapixels",
  "resolutionMultiple",
  "upscaleMegapixels",
  "duration",
  "fps",
  "firstFrame",
  "lastFrame",
  "referenceImages",
  "referenceVideos",
  "referenceAudios",
  "generateAudio",
] as const;

export const COMFYUI_VALUE_TYPE_OPTIONS = [
  { value: "string", label: "文本" },
  { value: "integer", label: "整数" },
  { value: "number", label: "数值" },
  { value: "boolean", label: "布尔" },
  { value: "string_list", label: "文本列表" },
  { value: "uploaded_image", label: "上传图片" },
  { value: "uploaded_video", label: "上传视频" },
  { value: "uploaded_audio", label: "上传音频" },
] as const;

export const COMFYUI_MEDIA_TYPE_OPTIONS = [
  { value: "image", label: "图片" },
  { value: "video", label: "视频" },
  { value: "audio", label: "音频" },
  { value: "file", label: "文件" },
] as const;

export const COMFYUI_OUTPUT_ROLE_OPTIONS = [
  { value: "primary", label: "主结果" },
  { value: "cover", label: "视频封面" },
  { value: "auxiliary", label: "附加结果" },
] as const;

export function getComfyUiBusinessFields(
  modelType: ComfyUiWorkflowModelType,
): string[] {
  return [
    ...COMFYUI_COMMON_INPUTS,
    ...(modelType === 2 ? COMFYUI_IMAGE_INPUTS : COMFYUI_VIDEO_INPUTS),
  ];
}

export function isComfyUiMediaField(field: string): boolean {
  return [
    "referenceImages",
    "firstFrame",
    "lastFrame",
    "referenceVideos",
    "referenceAudios",
  ].includes(field);
}

export function updateComfyUiInputBinding(
  row: FlatComfyUiInputBinding,
  patch: Partial<FlatComfyUiInputBinding>,
  nodes: ComfyUiNodeOption[],
): FlatComfyUiInputBinding {
  const next = { ...row, ...patch };
  if (patch.nodeId !== undefined) {
    next.inputName =
      nodes.find((node) => node.id === patch.nodeId)?.inputNames[0] || "";
  }
  if (!isComfyUiMediaField(next.businessField)) {
    delete next.optional;
  }
  return next;
}

export function parseComfyUiNodes(
  apiWorkflowJson: string,
): ComfyUiNodeOption[] {
  if (!apiWorkflowJson.trim()) return [];
  const parsed = JSON.parse(apiWorkflowJson) as Record<string, unknown>;
  if (!parsed || Array.isArray(parsed) || typeof parsed !== "object") {
    throw new Error("API-format 工作流必须是 JSON 对象");
  }
  if ("nodes" in parsed || "links" in parsed) {
    throw new Error("检测到 UI-format，请在 ComfyUI 中使用 Export (API) 导出");
  }
  return Object.entries(parsed).map(([id, rawNode]) => {
    const node = rawNode as {
      class_type?: unknown;
      inputs?: unknown;
      _meta?: unknown;
    };
    if (
      !node ||
      typeof node !== "object" ||
      typeof node.class_type !== "string"
    ) {
      throw new Error(`节点 ${id} 缺少 class_type`);
    }
    if (
      !node.inputs ||
      Array.isArray(node.inputs) ||
      typeof node.inputs !== "object"
    ) {
      throw new Error(`节点 ${id} 缺少 inputs 对象`);
    }
    const metadata =
      node._meta && !Array.isArray(node._meta) && typeof node._meta === "object"
        ? (node._meta as { title?: unknown })
        : undefined;
    const title =
      typeof metadata?.title === "string" ? metadata.title.trim() : "";
    return {
      id,
      classType: node.class_type,
      title: title || undefined,
      inputNames: Object.keys(node.inputs as Record<string, unknown>),
    };
  });
}

export function formatComfyUiNodeLabel(node: ComfyUiNodeOption): string {
  return node.title
    ? `${node.id} · ${node.title}（${node.classType}）`
    : `${node.id} · ${node.classType}`;
}

/** 仅扩展标准 H3 六图连线，保留自定义工作流和已发布版本。 */
export function expandH3References(apiWorkflowJson: string, bindings: ComfyUiInputBindings) {
  const images = bindings.referenceImages;
  if (images?.length !== 6) {
    return null;
  }
  const graph: Record<string, { class_type: string; inputs: Record<string, unknown>; _meta?: { title: string } }> =
    JSON.parse(apiWorkflowJson);
  const nodeId = images[0].nodeId;
  const node = graph[nodeId];
  const prefix = "ref_images.ref_image_";
  if (node?.class_type !== "MiniMaxH3ReferenceToVideo"
      || Object.keys(node.inputs).filter((key) => key.startsWith("ref_images.")).length !== images.length) {
    return null;
  }
  const ordered = [...images].sort((a, b) => Number(a.index) - Number(b.index));
  const loaders = new Set<string>();
  for (const [index, binding] of ordered.entries()) {
    const link = node.inputs[binding.inputName];
    if (binding.nodeId !== nodeId || binding.index !== index || binding.inputName !== prefix + index
        || binding.valueType !== "uploaded_image" || Boolean(binding.optional) !== (index > 0)
        || !Array.isArray(link) || link[1] !== 0 || graph[link[0]]?.class_type !== "LoadImage"
        || loaders.has(link[0])) {
      return null;
    }
    loaders.add(link[0]);
  }
  // API 图按数字节点编号展示，新增加载节点排在原有六张之后。
  let nextId = Math.max(0, ...Object.keys(graph).map(Number).filter(Number.isSafeInteger)) + 1;
  for (let index = ordered.length; index < 9; index++) {
    const inputName = prefix + index;
    graph[nextId] = {
      class_type: "LoadImage",
      inputs: { image: `h3-ref-${index + 1}.png` },
      _meta: { title: `加载图像-${index + 1}` },
    };
    node.inputs[inputName] = [String(nextId), 0];
    ordered.push({ nodeId, inputName, valueType: "uploaded_image", index, optional: true });
    nextId++;
  }
  return {
    apiWorkflowJson: JSON.stringify(graph),
    inputBindings: { ...bindings, referenceImages: ordered },
  };
}

export function flattenInputBindings(
  bindings: ComfyUiInputBindings,
): FlatComfyUiInputBinding[] {
  return Object.entries(bindings).flatMap(([businessField, items]) =>
    items.map((item) => ({ ...item, businessField })),
  );
}

export function groupInputBindings(
  rows: FlatComfyUiInputBinding[],
): ComfyUiInputBindings {
  return rows.reduce<ComfyUiInputBindings>((result, row) => {
    const { businessField, ...binding } = row;
    result[businessField] = [...(result[businessField] || []), binding];
    return result;
  }, {});
}

export function parseInputBindingsJson(value: string): ComfyUiInputBindings {
  if (!value.trim()) {
    return {};
  }
  const parsed = JSON.parse(value) as ComfyUiInputBindings;
  if (!parsed || Array.isArray(parsed) || typeof parsed !== "object") {
    throw new Error("输入绑定必须是 JSON 对象");
  }
  return parsed;
}

export function parseOutputBindingsJson(value: string): ComfyUiOutputBinding[] {
  if (!value.trim()) {
    return [];
  }
  const parsed = JSON.parse(value) as ComfyUiOutputBinding[];
  if (!Array.isArray(parsed)) {
    throw new Error("输出绑定必须是 JSON 数组");
  }
  return parsed;
}
