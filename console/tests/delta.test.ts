import { it, expect } from "vitest";
import {
  display,
  selection,
  signed,
  title,
  notice,
  type Delta,
  type Line,
} from "../src/delta";
it("差额字符串不经过浮点，空值和分组不存在分开标记", () => {
  expect(signed("0")).toBe("0");
  expect(signed("-0.000012")).toBe("-0.000012");
  expect(signed("9999999999999999.99")).toBe("+9999999999999999.99");
  expect(display(null, 1)).toBe("无值");
  expect(display(null, null)).toBe("—");
  expect(display("0", 1)).toBe("0");
});
it("默认展示差异，搜索与状态取交集，未发布标签不显示", () => {
  const rows = [
    { label: "上海A", status: "changed" },
    { label: "上海B", status: "same" },
    { label: "杭州", status: "removed" },
    { label: null, status: "added" },
    { label: null, status: "same" },
  ] as Line[];
  expect(selection(rows, "diff", " 上海")).toEqual([rows[0]]);
  expect(selection(rows, "all", "上海")).toHaveLength(2);
  expect(selection(rows, "removed", "杭州")).toEqual([rows[2]]);
  expect(selection(rows, "same", "空值")).toEqual([rows[4]]);
  expect(title(rows[3])).toContain("名称未发布");
});
it("合计一样仍提醒检查分布，口径变化不提示可比", () => {
  const d = {
    removed: 1,
    totals: [{ value: { before: "25", after: "25" } }],
  } as Delta;
  expect(notice(d)).toContain("合计未变");
  expect(notice(d)).toContain("完整数据");
  expect(notice({ ...d, reason: "定义变化" })).toBe("定义变化");
  expect(notice({ ...d, removed: 0 })).toContain("统计一致");
});
