import { requestDecision } from "./confirmation";

export function askDiscard(
  object: string,
  detail: string,
  action = "放弃修改并离开",
) {
  return requestDecision({
    title: object + "尚未保存",
    detail,
    action,
    tone: "leave",
  });
}
export async function afterLeave(
  allowed: boolean | Promise<boolean>,
  next: () => unknown,
) {
  if (await allowed) next();
}
