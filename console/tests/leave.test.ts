import { it, expect, vi } from "vitest";
import { askDiscard, afterLeave } from "../src/leave";
import { decide, pending } from "../src/confirmation";

it("待确认期间不覆盖原目标，取消后不执行跳转", async () => {
  const move = vi.fn();
  const first = afterLeave(askDiscard("连接修改", "保留连接"), move);
  expect(await askDiscard("看板", "保留看板")).toBe(false);
  expect(pending.value?.title).toBe("连接修改尚未保存");
  decide(false);
  await first;
  expect(move).not.toHaveBeenCalled();
  expect(pending.value).toBeUndefined();
});
it("必须明确放弃才能离开，关闭事件不会二次执行", async () => {
  const move = vi.fn();
  const next = afterLeave(askDiscard("词典修改", "保留词典"), move);
  decide(true);
  decide(true);
  await next;
  expect(move).toHaveBeenCalledOnce();
});
