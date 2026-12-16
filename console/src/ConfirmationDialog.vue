<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from "vue";
import {
  FilePenLine,
  TriangleAlert,
  CircleCheck,
  Trash2,
  X,
} from "lucide-vue-next";
import { pending, decide } from "./confirmation";

const editing = computed(() => pending.value?.tone === "leave");
const icons = {
  leave: FilePenLine,
  danger: Trash2,
  review: CircleCheck,
  warning: TriangleAlert,
};
let trigger: HTMLElement | null = null;
const modal = ref<HTMLDialogElement>();
const stay = ref<HTMLButtonElement>();
watch(
  pending,
  (request) => {
    if (request && modal.value) {
      modal.value.showModal();
      stay.value?.focus({ preventScroll: true });
    }
  },
  { flush: "post" },
);
watch(
  pending,
  (request) => {
    if (request)
      trigger =
        document.activeElement instanceof HTMLElement
          ? document.activeElement
          : null;
  },
  { flush: "sync" },
);
function finish(allowed = false) {
  modal.value?.close();
  decide(allowed);
  // 异步操作取消后，等加载状态解除再归还焦点。不能抢走下一个弹窗的焦点。
  const origin = trigger;
  trigger = null;
  if (!allowed && origin)
    requestAnimationFrame(() => {
      if (
        !pending.value &&
        origin.isConnected &&
        document.activeElement === document.body
      )
        origin.focus({ preventScroll: true });
    });
}
function cycle(event: KeyboardEvent) {
  const buttons = modal.value?.querySelectorAll("button");
  if (!buttons?.length) return;
  const first = buttons[0],
    last = buttons[buttons.length - 1];
  if (
    event.shiftKey
      ? document.activeElement === first
      : document.activeElement === last
  ) {
    event.preventDefault();
    (event.shiftKey ? last : first).focus();
  }
}
onBeforeUnmount(() => finish());
</script>
<template>
  <dialog
    v-if="pending"
    ref="modal"
    class="action-dialog"
    :data-tone="pending.tone"
    aria-modal="true"
    @keydown.tab="cycle"
    aria-labelledby="action-title"
    aria-describedby="action-message"
    @cancel.prevent="finish()"
  >
    <button
      class="dismiss"
      type="button"
      :aria-label="editing ? '关闭并继续编辑' : '关闭并取消'"
      @click="finish()"
    >
      <X :size="18" />
    </button>
    <div class="body">
      <span class="mark"
        ><component :is="icons[pending.tone]" :size="22" aria-hidden="true"
      /></span>
      <div>
        <h2 id="action-title">{{ pending.title }}</h2>
        <p id="action-message">{{ pending.detail }}</p>
      </div>
    </div>
    <footer>
      <button
        type="button"
        :class="pending.tone === 'review' ? 'primary' : 'discard'"
        @click="finish(true)"
      >
        {{ pending.action }}
      </button>
      <button
        ref="stay"
        type="button"
        autofocus
        :class="{ primary: editing }"
        @click="finish()"
      >
        {{ editing ? "继续编辑" : "取消" }}
      </button>
    </footer>
  </dialog>
</template>
<style scoped>
.action-dialog {
  position: fixed;
  inset: 0;
  margin: auto;
  padding: 0;
  color: var(--ink);
  background: var(--panel);
  border: 1px solid var(--edge);
  border-radius: 14px;
  box-shadow: 0 18px 60px #07173730;
  width: min(460px, calc(100vw - 32px));
  max-height: calc(100dvh - 32px);
  overflow: auto;
}
.action-dialog::backdrop {
  background: rgb(14 28 53 / 40%);
}
.body {
  display: flex;
  align-items: flex-start;
  gap: 14px;
  padding: 26px 40px 23px 24px;
}
.mark {
  display: grid;
  place-items: center;
  flex: none;
  width: 42px;
  height: 42px;
  border-radius: 12px;
  color: #a95108;
  background: #fff1d7;
}
[data-tone="danger"] .mark {
  background: #ffebe8;
  color: #b42318;
}
[data-tone="review"] .mark {
  background: #e6efff;
  color: #2551ce;
}
.body > div {
  min-width: 0;
}
h2 {
  overflow-wrap: anywhere;
  margin: 1px 0 9px;
  font-size: 18px;
  letter-spacing: 0;
  line-height: 1.5;
}
p {
  color: var(--muted);
  font-size: 14px;
  line-height: 1.75;
  margin: 0;
  overflow-wrap: anywhere;
}
footer {
  border-top: 1px solid var(--edge);
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding: 16px 24px;
  flex-wrap: wrap;
}
.dismiss {
  position: absolute;
  top: 12px;
  right: 12px;
  border: 0;
  background: transparent;
  color: var(--muted);
  padding: 6px;
  min-height: 30px;
}
.dismiss:hover {
  background: var(--bg);
}
.discard {
  color: #b42318;
  background: var(--panel);
}
.discard:hover {
  background: #fff2f0;
  border-color: #efada8;
}
:root[data-theme="dark"] .discard {
  color: #ffb8ae;
}
:root[data-theme="dark"] .discard:hover {
  background: #53241f;
}
@media (max-width: 480px) {
  .body {
    padding: 22px 34px 18px 16px;
    gap: 10px;
  }
  .mark {
    width: 34px;
    height: 34px;
  }
  footer {
    padding: 14px;
    gap: 8px;
  }
  footer button {
    font-size: 13px;
    padding: 9px 11px;
  }
}
</style>
