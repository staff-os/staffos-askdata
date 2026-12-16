import { onScopeDispose, shallowRef } from "vue";

type Tone = "danger" | "review" | "warning";
type Decision = {
  title: string;
  detail: string;
  action: string;
  tone: Tone | "leave";
  resolve: (allowed: boolean) => void;
  owner?: symbol;
};
export const pending = shallowRef<Decision>();

// 离开编辑和业务操作共用一个入口。重复请求不能替换已经展示的后果。
export function requestDecision(options: Omit<Decision, "resolve">) {
  if (pending.value) return Promise.resolve(false);
  return new Promise<boolean>((resolve) => {
    pending.value = { ...options, resolve };
  });
}

export function decide(allowed: boolean) {
  const active = pending.value;
  pending.value = undefined;
  active?.resolve(allowed);
}

export function useConfirmation() {
  const owner = Symbol();
  let active = true;
  onScopeDispose(() => {
    active = false;
    if (pending.value?.owner === owner) decide(false);
  });
  return async (
    title: string,
    detail: string,
    action: string,
    tone: Tone = "danger",
  ) => {
    if (!active) return false;
    const accepted = await requestDecision({
      title,
      detail,
      action,
      tone,
      owner,
    });
    return active && accepted;
  };
}
