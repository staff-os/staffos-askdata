import { effectScope } from "vue";
import { expect, it } from "vitest";
import { useConfirmation, decide, pending } from "../src/confirmation";
import { askDiscard } from "../src/leave";

it("审批期间不能替换操作。组件卸载时取消，遗留回调也不能重新打开", async () => {
  const owner = effectScope();
  const other = effectScope();
  const ask = owner.run(useConfirmation)!;
  const second = other.run(useConfirmation)!;
  const result = ask("发布指标", "送审版本", "发布", "review");
  expect(await second("删除", "另一对象", "删除")).toBe(false);
  expect(await askDiscard("词典", "离开")).toBe(false);
  other.stop();
  expect(pending.value?.title).toBe("发布指标");
  owner.stop();
  expect(await result).toBe(false);
  expect(pending.value).toBeUndefined();
  expect(await ask("发布指标", "旧对象", "发布")).toBe(false);
});
it("确认后执行前已离开当前组件，旧操作失效", async () => {
  const owner = effectScope();
  const ask = owner.run(useConfirmation)!;
  const result = ask("撤回数据集", "停止查询", "撤回");
  decide(true);
  owner.stop();
  expect(await result).toBe(false);
});
it("连续确认授权时第二步仍需确认", async () => {
  const owner = effectScope();
  const ask = owner.run(useConfirmation)!;
  const first = ask("从头配置", "不可再导入", "继续", "warning");
  decide(true);
  expect(await first).toBe(true);
  const last = ask("应用授权", "组织生效", "应用", "warning");
  decide(false);
  expect(await last).toBe(false);
  owner.stop();
});
