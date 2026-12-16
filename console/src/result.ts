interface Row {
  label: string;
  previous: number | null;
  current: number | null;
  growth: number | null;
}
export interface Result {
  id?: string;
  parser?: string;
  links?: Record<string, import("./boards").Link>;
  drillGroup?: "channel" | "region" | "total";
  dimensions?: string[];
  regions?: string[];
  modelMs?: number;
  modelStatus?: string;
  start: string;
  status: string;
  chart?: string;
  layout?: string;
  widgets?: Result[];
  batch: string;
  definition: string[];
  total: Row;
  rows: Row[];
  unit: string;
  version: string;
  middle: string;
  end: string;
  message?: string;
  choices?: string[];
  plan: { region?: string; channel?: string; group: string };
}

const parsers: Record<string, string> = {
  model: "模型解析",
  rule: "规则解析",
  history: "历史条件重算",
  adjustment: "条件重算",
  drill: "图表下钻",
};
export function executionName(parser: string) {
  return parsers[parser] || "查询重算";
}
