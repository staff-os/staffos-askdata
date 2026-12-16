<script setup lang="ts">
import { askDiscard, afterLeave } from "../leave";
import { computed, ref, onBeforeUnmount } from "vue";
import {
  ArrowLeft,
  CheckCircle2,
  KeyRound,
  ShieldCheck,
  Search,
  ChevronLeft,
  ChevronRight,
  LockKeyhole,
} from "lucide-vue-next";
import { api, busy, error, run } from "../api";
import { type Directory, type Source, typeName, frequency } from "./model";
import { findPeers, peers, selectedItems } from "./credentials";
import { limit } from "./batch";
import SourceIcon from "./SourceIcon.vue";

const props = defineProps<{ source: Source; dir: Directory }>();
const emit = defineEmits<{ leave: [source: Source] }>();
interface Check {
  ticket: string;
  seconds: number;
  verified: { id: string; columns: number }[];
}
const s = props.source;
const endpoint = props.dir.connections.find((c) => c.ref === s.ref)!.endpoint!;
const list = peers(s, props.dir);
const q = ref(""),
  page = ref(1),
  selection = ref([s.id]),
  secret = ref(""),
  tested = ref<Check>(),
  remaining = ref(0),
  done = ref(0);
const matches = computed(() => findPeers(list, q.value));
const pages = computed(() => Math.max(1, Math.ceil(matches.value.length / 8)));
const shown = computed(() =>
  matches.value.slice((page.value - 1) * 8, page.value * 8),
);
const chosen = computed(() => selectedItems(list, selection.value));
const included = computed(() =>
  list.filter((v) => selection.value.includes(v.id)),
);
const more = computed(() =>
  matches.value.filter((v) => !v.paused && !selection.value.includes(v.id)),
);
const route = "sources?credentials=";
let timer: number | undefined;
function clearTest() {
  window.clearInterval(timer);
  tested.value = undefined;
  remaining.value = 0;
}
function release() {
  const ticket = tested.value?.ticket;
  clearTest();
  if (ticket && !done.value)
    void api(route + "cancel", { ticket }).catch(() => {
      /* 票据也会自动过期 */
    });
}
onBeforeUnmount(() => {
  secret.value = "";
  release();
});
function canLeave() {
  return (
    !busy.value &&
    (done.value > 0 ||
      (!secret.value && !tested.value && selection.value.length === 1) ||
      askDiscard(
        "凭据修改",
        "离开后，本次填写的凭据将清除。已保存的连接保持不变。",
      ))
  );
}
defineExpose({ canLeave });
function reset() {
  release();
  error.value = "";
  q.value = "";
  page.value = 1;
}
async function verify() {
  const request = api<Check>(route + "check", {
    items: chosen.value,
    password: secret.value,
  });
  secret.value = "";
  const result = await request;
  tested.value = result;
  remaining.value = result.seconds;
  const end = Date.now() + result.seconds * 1000;
  timer = window.setInterval(() => {
    remaining.value = Math.max(0, Math.ceil((end - Date.now()) / 1000));
    if (!remaining.value) window.clearInterval(timer);
  }, 1000);
  window.scrollTo(0, 0);
}
async function apply() {
  if (!tested.value || !remaining.value) return;
  try {
    const response = await api<{ updated: number }>(route + "apply", {
      ticket: tested.value.ticket,
    });
    done.value = response.updated;
    window.clearInterval(timer);
    window.scrollTo(0, 0);
  } catch (e) {
    clearTest();
    throw e;
  }
}
</script>
<template>
  <div class="renew">
    <button
      class="dc-link"
      :disabled="busy"
      @click="afterLeave(canLeave(), () => emit('leave', s))"
    >
      <ArrowLeft :size="16" />返回连接详情
    </button>
    <div class="dc-heading">
      <div>
        <h1>
          {{ done ? "凭据已更新" : tested ? "确认更新范围" : "更新凭据" }}
        </h1>
        <p>仅更新 Askdata 保存的直连密码，源库账号和密码保持不变。</p>
      </div>
    </div>
    <section class="dc-card dc-block target">
      <div class="dc-line">
        <SourceIcon :kind="endpoint.engine" />
        <div>
          <b>{{ typeName(endpoint.engine) }}</b
          ><small>{{ endpoint.host }} · {{ endpoint.port }}</small>
        </div>
      </div>
      <div>
        <small>数据库 / 模式</small
        ><b>{{ endpoint.database }} / {{ endpoint.schema }}</b>
      </div>
      <div>
        <small>只读账号</small><b>{{ endpoint.user }}</b>
      </div>
      <div>
        <small>当前连接</small><b>{{ s.name }}</b>
      </div>
    </section>
    <div class="renew-grid">
      <section class="dc-card">
        <div class="bar">
          <h2>
            <KeyRound :size="16" />{{ tested ? "本次连接" : "同账号直连" }}
          </h2>
          <span class="counter">{{
            tested
              ? included.length + " 个连接"
              : "已选 " + chosen.length + " / " + limit
          }}</span>
        </div>
        <template v-if="!tested">
          <div class="bar controls">
            <div class="search">
              <Search :size="15" /><input
                type="search"
                aria-label="筛选同账号直连"
                v-model="q"
                @input="page = 1"
                :disabled="busy"
                placeholder="搜索连接名或表名"
              />
            </div>
            <div class="dc-actions">
              <button
                class="dc-link"
                :disabled="
                  busy || !more.length || chosen.length + more.length > limit
                "
                @click="selection.push(...more.map((v) => v.id))"
              >
                选择匹配项
              </button>
              <button
                class="dc-link"
                :disabled="busy || chosen.length === 1"
                @click="selection = [s.id]"
              >
                仅当前连接
              </button>
            </div>
          </div>
          <p v-if="chosen.length + more.length > limit" class="tip">
            一次最多 {{ limit }} 个，请缩小搜索范围或逐条勾选。
          </p>
        </template>
        <div
          v-for="entry in tested ? included : shown"
          :key="entry.id"
          class="item"
          :class="{ picked: !tested && selection.includes(entry.id) }"
        >
          <label class="dc-line">
            <CheckCircle2 v-if="tested" class="ok" :size="17" />
            <input
              v-else
              type="checkbox"
              v-model="selection"
              :value="entry.id"
              :aria-label="'更新 ' + entry.name"
              :disabled="
                busy ||
                entry.id === s.id ||
                entry.paused ||
                (!selection.includes(entry.id) && chosen.length >= limit)
              "
            />
            <span
              ><b>{{ entry.name }}</b>
              <span class="badge" v-if="entry.id === s.id">当前</span
              ><small>{{ entry.object }} · v{{ entry.revision }}</small></span
            >
          </label>
          <span class="state" v-if="!tested">{{
            entry.paused ? "已暂停" : frequency(entry.intervalMinutes)
          }}</span>
          <span class="ok" v-else
            >{{ done ? "已更新" : "通过" }} ·
            {{ tested.verified.find((c) => c.id === entry.id)?.columns }}
            个字段</span
          >
        </div>
        <p v-if="!tested && !matches.length" class="tip">
          没有匹配的连接，已选范围仍然保留。
        </p>
        <div class="dc-pagination" v-if="!tested && pages > 1">
          <button
            :disabled="page === 1"
            aria-label="上一页直连"
            @click="page--"
          >
            <ChevronLeft :size="16" /></button
          >{{ page }} / {{ pages
          }}<button
            aria-label="下一页直连"
            :disabled="page >= pages"
            @click="page++"
          >
            <ChevronRight :size="16" />
          </button>
        </div>
      </section>
      <section class="dc-card dc-block side">
        <template v-if="done"
          ><h2>
            <CheckCircle2 class="ok" :size="19" />已更新 {{ done }} 个连接
          </h2>
          <p>每个连接已独立保存新凭据。可以在连接详情的运行记录中核对更新。</p>
          <button class="primary" @click="emit('leave', s)" :disabled="busy">
            完成
          </button></template
        >
        <template v-else-if="tested">
          <h2><ShieldCheck :size="18" />只读验证通过</h2>
          <p>
            请核对所选连接。确认时会重新检查每个对象，任何一项失败都不会覆盖已有凭据。
          </p>
          <p v-if="remaining">
            请在 {{ Math.floor(remaining / 60) }} 分
            {{ remaining % 60 }} 秒内确认。
          </p>
          <p v-else role="alert">验证已过期，请重新验证。</p>
          <div class="dc-actions">
            <button :disabled="busy" @click="reset">重新选择</button
            ><button
              class="primary"
              :disabled="busy || !remaining"
              @click="run(apply)"
            >
              {{ busy ? "正在复核" : "确认更新" }}
            </button>
          </div>
        </template>
        <form v-else @submit.prevent="run(verify)">
          <h2><LockKeyhole :size="17" />验证新密码</h2>
          <p>
            请输入该只读账号在源库已生效的密码。验证时仅检查所选对象的字段。
          </p>
          <label
            >数据库新密码<input
              required
              type="password"
              autocomplete="new-password"
              :disabled="busy"
              v-model="secret"
              placeholder="请输入新密码"
          /></label>
          <button
            type="submit"
            class="primary"
            :disabled="
              busy || !secret || !chosen.length || chosen.length > limit
            "
          >
            {{ busy ? "正在验证" : "验证所选连接" }}
          </button>
        </form>
        <div class="note">
          保留连接版本、字段映射、待发布批次和复核排期。未选择的连接仍使用原凭据。
        </div>
      </section>
    </div>
  </div>
</template>
<style scoped>
.renew p {
  font-size: 13px;
  color: var(--muted);
  line-height: 1.75;
}
.dc-heading p {
  margin: 6px 0 0;
}
.target {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 20px;
  align-items: center;
  overflow-wrap: anywhere;
}
.target > div + div {
  padding-left: 18px;
  border-left: 1px solid var(--edge);
}
.target small {
  margin: 0 0 4px;
}
.target .dc-line small {
  margin: 4px 0 0;
}
.renew-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.75fr) minmax(310px, 1fr);
  gap: 18px;
  align-items: start;
}
.bar,
.item {
  padding: 16px 20px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.controls {
  padding-top: 0;
}
.search {
  position: relative;
  flex: 1;
  min-width: min(100%, 180px);
}
.search svg {
  position: absolute;
  left: 11px;
  top: 11px;
  color: var(--muted);
}
.renew .search input {
  padding-left: 34px;
  width: 100%;
}
.counter,
.state,
.note,
.tip {
  color: var(--muted);
  font-size: 13px;
}
.tip {
  padding: 0 20px 14px;
  margin: 0;
}
.item {
  border-top: 1px solid var(--edge);
  overflow-wrap: anywhere;
}
.item label {
  margin: 0;
  flex: 1;
  font-weight: 400;
  cursor: pointer;
  min-width: 145px;
}
.item input {
  width: 16px;
  height: 16px;
  flex: none;
  margin: 0;
  accent-color: var(--green);
}
.picked {
  background: color-mix(in srgb, var(--tint) 52%, var(--panel));
}
.badge {
  color: var(--green);
  margin-left: 5px;
  font-size: 12px;
}
.ok {
  font-size: 13px;
  color: var(--success);
}
.side h2 {
  margin-bottom: 10px;
}
.side form label {
  display: block;
  margin: 16px 0;
  font-weight: 550;
  font-size: 13px;
}
.renew .side form input {
  display: block;
  margin-top: 7px;
  width: 100%;
  font-weight: 400;
}
.side form button {
  width: 100%;
}
.note {
  margin-top: 20px;
  border-top: 1px solid var(--edge);
  padding-top: 14px;
  line-height: 1.8;
}
@media (max-width: 980px) {
  .renew-grid {
    grid-template-columns: 1fr;
    gap: 0;
  }
  .target {
    grid-template-columns: 1fr 1fr;
    gap: 14px;
  }
  .target > div + div {
    padding: 0;
    border: 0;
  }
  .item,
  .bar {
    padding: 14px;
  }
  .item {
    gap: 8px;
  }
  .side {
    min-width: 0;
  }
}
</style>
