<script setup lang="ts">
import { askDiscard, afterLeave } from "../leave";
import { ref, computed, onMounted, watch, nextTick } from "vue";
import {
  ArrowLeft,
  ArrowRight,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Columns3,
  KeyRound,
  RefreshCw,
  Search,
  Table2,
  X,
} from "lucide-vue-next";
import { api, busy, run, error } from "../api";
import { type Directory, type Source, type Column, typeName } from "./model";
import { type Picked, matchObjects, namesInUse, limit } from "./batch";
import SourceIcon from "./SourceIcon.vue";

const props = defineProps<{ source: Source; dir: Directory }>();
const emit = defineEmits<{ leave: [next?: Source] }>();
const s = props.source;
const db = props.dir.connections.find((c) => c.ref === s.ref)!;
const base = { source: s.id, revision: s.revision };
const tables = ref<string[]>(),
  used = ref(new Map<string, string>()),
  picked = ref<Picked[]>([]);
const term = ref(""),
  onlyNew = ref(false),
  page = ref(1),
  review = ref(false),
  created = ref<Source[]>([]);
const focus = ref(""),
  fields = ref<Column[]>(),
  problem = ref(""),
  fieldSearch = ref(""),
  preview = ref<HTMLElement>();
const visibleFields = computed(() =>
  fields.value?.filter((f) =>
    (f.name + " " + f.description)
      .toLowerCase()
      .includes(fieldSearch.value.trim().toLowerCase()),
  ),
);
const size = 8;
const filtered = computed(() =>
  matchObjects(
    tables.value || [],
    db.schema,
    term.value,
    used.value,
    onlyNew.value,
  ),
);
const pages = computed(() =>
  Math.max(1, Math.ceil(filtered.value.length / size)),
);
const shown = computed(() =>
  filtered.value.slice((page.value - 1) * size, page.value * size),
);
const available = computed(() => shown.value.filter((t) => !used.value.has(t)));
const selected = computed(() => new Set(picked.value.map((v) => v.object)));
const missing = computed(() =>
  available.value.filter((t) => !selected.value.has(t)),
);
const issues = computed(() =>
  namesInUse(
    picked.value,
    props.dir.sources.map((v) => v.name),
  ),
);
watch([term, onlyNew], () => (page.value = 1));
let serial = 0;
async function load() {
  serial++;
  focus.value = "";
  tables.value = undefined;
  page.value = 1;
  const result = await api<{
    objects: string[];
    existing: Record<string, string>;
  }>("sources?objects=list", base);
  used.value = new Map(Object.entries(result.existing));
  tables.value = result.objects;
}
onMounted(() => run(load));
async function inspect(object: string) {
  const request = ++serial;
  focus.value = object;
  problem.value = "";
  fields.value = undefined;
  fieldSearch.value = "";
  await nextTick();
  if (window.matchMedia("(max-width:980px)").matches)
    preview.value?.scrollIntoView({ block: "start" });
  try {
    const columns = await api<Column[]>("sources?objects=fields", {
      ...base,
      object,
    });
    if (serial === request) fields.value = columns;
  } catch (e) {
    if (serial === request)
      problem.value = e instanceof Error ? e.message : "字段读取失败";
  }
}
function toggle(object: string) {
  if (selected.value.has(object))
    picked.value = picked.value.filter((v) => v.object !== object);
  else if (!used.value.has(object) && picked.value.length < limit)
    picked.value.push({ object, name: object });
}
function togglePage() {
  if (missing.value.length) {
    for (const t of missing.value) toggle(t);
  } else
    picked.value = picked.value.filter(
      (v) => !available.value.includes(v.object),
    );
}
function canLeave() {
  return (
    !busy.value &&
    (!picked.value.length ||
      !!created.value.length ||
      askDiscard("选表配置", "离开后，本次选择的表和修改的名称将丢失。"))
  );
}
defineExpose({ canLeave });
async function refresh() {
  if (await canLeave()) {
    picked.value = [];
    run(load);
  }
}
function stage(next: boolean) {
  review.value = next;
  error.value = "";
  window.scrollTo(0, 0);
}
async function save() {
  created.value = await api<Source[]>("sources?objects=add", {
    ...base,
    items: picked.value.map((i) => ({ object: i.object, name: i.name.trim() })),
  });
  window.scrollTo(0, 0);
}
</script>
<template>
  <div class="batch-tables">
    <button
      class="dc-link"
      :disabled="busy"
      @click="
        afterLeave(canLeave(), () =>
          emit('leave', created.length ? undefined : s),
        )
      "
    >
      <ArrowLeft :size="16" />{{
        created.length ? "返回连接列表" : "返回连接详情"
      }}
    </button>
    <div class="dc-heading">
      <div>
        <h1>
          {{
            created.length
              ? "已添加 " + created.length + " 个连接"
              : review
                ? "确认连接清单"
                : "添加同库表"
          }}
        </h1>
        <div class="dc-kicker">
          <SourceIcon :kind="db.engine" />{{ s.name }} ·
          {{ typeName(db.engine) }} · {{ db.schema }}
        </div>
      </div>
      <button
        v-if="!created.length && !review"
        :disabled="busy"
        @click="refresh"
      >
        <RefreshCw :size="15" />刷新表目录
      </button>
    </div>
    <section v-if="created.length" class="dc-card dc-block">
      <h2><CheckCircle2 :size="19" />保存成功</h2>
      <p>
        新连接使用手动复核。打开连接可继续创建数据集，原连接和已发布数据不变。
      </p>
      <div class="entry" v-for="item in created" :key="item.id">
        <div>
          <b>{{ item.name }}</b
          ><small>{{ db.schema }}.{{ item.object }}</small>
        </div>
        <button
          :disabled="busy"
          :aria-label="'打开连接 ' + item.name"
          @click="emit('leave', item)"
        >
          打开连接<ArrowRight :size="14" />
        </button>
      </div>
    </section>
    <template v-else-if="review">
      <section class="dc-card dc-block">
        <h2>为每张表设置连接名称</h2>
        <p>
          {{
            db.endpoint
              ? "使用原连接的只读账号。凭据分别加密保存，后续可在连接详情中批量更新凭据。"
              : "使用同一站点引用，账号和授权范围由站点统一维护。"
          }}新连接不继承字段映射、复核计划或数据集授权。
        </p>
        <div class="entry" v-for="(v, i) in picked" :key="v.object">
          <span class="dc-line"
            ><Table2 :size="16" />{{ db.schema }}.{{ v.object }}</span
          >
          <div class="rename">
            <input
              :disabled="busy"
              maxlength="64"
              :aria-label="'连接名称 ' + v.object"
              :aria-invalid="!!issues[i]"
              v-model="v.name"
            /><small v-if="issues[i]" class="bad">{{ issues[i] }}</small>
          </div>
          <button
            :aria-label="'移除 ' + v.object"
            :disabled="busy"
            @click="
              toggle(v.object);
              if (!picked.length) stage(false);
            "
          >
            <X :size="14" />移除
          </button>
        </div>
      </section>
      <div class="dc-foot">
        <button :disabled="busy" @click="stage(false)">
          <ArrowLeft :size="15" />继续选表
        </button>
        <button
          class="primary"
          :disabled="busy || !picked.length || issues.some(Boolean)"
          @click="run(save)"
        >
          {{ busy ? "正在核对并保存" : "保存 " + picked.length + " 个连接" }}
        </button>
      </div>
    </template>
    <template v-else-if="tables">
      <div class="picker-grid">
        <section class="dc-card">
          <div class="bar">
            <h2>
              <Table2 :size="16" />表和视图
              <small>{{ filtered.length }} / {{ tables.length }}</small>
            </h2>
            <label class="dc-line"
              ><input type="checkbox" v-model="onlyNew" />仅看未接入</label
            >
          </div>
          <div class="lookup">
            <Search :size="15" /><input
              type="search"
              aria-label="搜索同库表"
              v-model="term"
              placeholder="按表名或模式搜索"
            />
          </div>
          <div class="bar bulk">
            <button
              class="dc-link"
              :disabled="
                !available.length || missing.length + picked.length > limit
              "
              @click="togglePage"
            >
              {{
                missing.length || !available.length ? "选中本页" : "取消本页"
              }}</button
            ><small>已接入 {{ used.size }} 个</small>
          </div>
          <div
            v-for="t in shown"
            :key="t"
            class="object"
            :class="{ active: focus === t }"
          >
            <input
              type="checkbox"
              :aria-label="'选择 ' + t"
              :checked="selected.has(t)"
              :disabled="
                used.has(t) || (!selected.has(t) && picked.length >= limit)
              "
              @change="toggle(t)"
            />
            <button
              :aria-label="'查看字段 ' + t"
              :aria-pressed="focus === t"
              @click="inspect(t)"
            >
              <span
                >{{ t
                }}<small v-if="used.has(t)"
                  >已接入 · {{ used.get(t) }}</small
                ></span
              ><ChevronRight :size="15" />
            </button>
          </div>
          <p v-if="!shown.length" class="empty">
            {{
              tables.length
                ? "没有匹配的表或视图"
                : "未发现可读对象，请检查账号授权"
            }}
          </p>
          <div class="dc-pagination">
            <button
              aria-label="上一页同库表"
              :disabled="page <= 1"
              @click="page--"
            >
              <ChevronLeft :size="16" /></button
            >{{ page }} / {{ pages
            }}<button
              aria-label="下一页同库表"
              :disabled="page >= pages"
              @click="page++"
            >
              <ChevronRight :size="16" />
            </button>
          </div>
        </section>
        <section class="dc-card preview" ref="preview">
          <div class="bar">
            <h2><Columns3 :size="16" />{{ focus || "字段结构" }}</h2>
            <small v-if="fields">{{ fields.length }} 个字段</small>
          </div>
          <template v-if="fields">
            <div class="lookup">
              <Search :size="15" /><input
                type="search"
                aria-label="筛选同库字段"
                v-model="fieldSearch"
                placeholder="搜索字段名、说明"
              />
            </div>
            <div class="dc-scroll">
              <table class="dc-table">
                <thead>
                  <tr>
                    <th>字段名</th>
                    <th>数据类型</th>
                    <th>说明</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="f in visibleFields" :key="f.name">
                    <td>
                      <KeyRound v-if="f.primary" :size="13" aria-label="主键" />
                      {{ f.name }}
                    </td>
                    <td>{{ f.physical || f.type }}</td>
                    <td>{{ f.description || "—" }}</td>
                  </tr>
                </tbody>
              </table>
              <p v-if="!visibleFields?.length" class="empty">无匹配字段</p>
            </div>
            <div class="bar" v-if="!used.has(focus)">
              <button
                :disabled="!selected.has(focus) && picked.length >= limit"
                @click="toggle(focus)"
              >
                {{ selected.has(focus) ? "取消选择" : "选择这张表" }}
              </button>
            </div>
          </template>
          <p v-else-if="problem" class="bad empty" role="alert">
            {{ problem }}
          </p>
          <p v-else class="empty">
            {{
              focus
                ? "正在读取字段…"
                : "点击左侧表名核对字段、主键和说明。勾选要添加的表，每张表会保存为独立连接。"
            }}
          </p>
        </section>
      </div>
      <div class="dc-foot">
        <span aria-live="polite"
          >已选择 {{ picked.length }} / {{ limit }} 张表</span
        >
        <div class="dc-actions">
          <button v-if="picked.length" class="dc-link" @click="picked = []">
            清空选择</button
          ><button
            class="primary"
            :disabled="!picked.length"
            @click="stage(true)"
          >
            确认清单<ArrowRight :size="15" />
          </button>
        </div>
      </div>
    </template>
    <p v-else-if="busy" role="status">正在读取可见表和视图…</p>
  </div>
</template>
<style scoped>
.picker-grid {
  display: grid;
  grid-template-columns: minmax(300px, 2fr) minmax(0, 3fr);
  gap: 18px;
  align-items: start;
}
.dc-kicker {
  margin: 8px 0 0;
  overflow-wrap: anywhere;
}
.bar,
.object,
.entry {
  display: flex;
  align-items: center;
  gap: 12px;
  justify-content: space-between;
  padding: 16px 20px;
  overflow-wrap: anywhere;
}
.bar {
  flex-wrap: wrap;
}
.bar small {
  margin: 0;
}
.lookup {
  position: relative;
  margin: 0 20px 12px;
}
.lookup svg {
  position: absolute;
  left: 12px;
  top: 11px;
  color: var(--muted);
}
.batch-tables .lookup input {
  width: 100%;
  padding-left: 35px;
}
.bulk {
  background: var(--bg);
  padding-block: 4px;
}
.object,
.entry {
  border-top: 1px solid var(--edge);
}
.object {
  padding-block: 0;
}
.object.active,
.object:hover {
  background: var(--tint);
}
.batch-tables .object button {
  background: transparent;
  border: 0;
  width: 100%;
  justify-content: space-between;
  text-align: left;
  padding: 8px 0;
  min-height: 46px;
  min-width: 0;
}
.object span,
.bar h2,
.entry > * {
  min-width: 0;
  overflow-wrap: anywhere;
}
.object input,
.bar input {
  margin: 0;
  width: 16px;
  height: 16px;
  accent-color: var(--green);
  cursor: pointer;
  flex: none;
}
.empty {
  padding: 36px 24px;
  text-align: center;
  color: var(--muted);
  line-height: 1.8;
}
.preview .dc-scroll {
  max-height: 418px;
}
.preview th {
  position: sticky;
  top: 0;
}
.preview td svg {
  color: var(--green);
}
.entry {
  padding-inline: 0;
}
.entry > span {
  flex: 1;
}
.rename {
  width: 42%;
}
.rename input {
  width: 100%;
}
.bad {
  color: var(--failure);
}
@media (max-width: 980px) {
  .picker-grid {
    grid-template-columns: minmax(0, 1fr);
    gap: 0;
  }
  .preview {
    scroll-margin-top: 18px;
  }
  .entry {
    flex-wrap: wrap;
  }
  .entry > span {
    flex-basis: 100%;
  }
  .rename {
    flex: 1;
    min-width: 128px;
  }
  .bar {
    padding: 12px;
  }
  .lookup {
    margin-inline: 12px;
  }
}
</style>
