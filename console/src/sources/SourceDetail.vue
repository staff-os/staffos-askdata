<script setup lang="ts">
import { ref, computed, onMounted, nextTick } from "vue";
import {
  ArrowLeft,
  KeyRound,
  Table2,
  Play,
  Pause,
  Trash2,
  ChevronRight,
  Cable,
  Database,
  History,
  GitFork,
  Columns3,
  ListChecks,
} from "lucide-vue-next";
import { api, allowed, busy, run, type Catalog } from "../api";
import { diagnose, reasons, type Diagnostic } from "./diagnosis";
import SourceProperties from "./SourceProperties.vue";
import SourceProfile from "./SourceProfile.vue";
import SourceImpact from "./SourceImpact.vue";
import SourceIcon from "./SourceIcon.vue";
import {
  engine,
  typeName,
  time,
  frequency,
  events,
  names,
  diff,
  actionHint,
  type Source,
  type Runs,
  type Directory,
  type Version,
  type Column,
} from "./model";
import { canModel, type Launch } from "../datasets";
const props = defineProps<{
  source: Source;
  dir: Directory;
  runs?: Runs;
  cat: Catalog;
}>();
const emit = defineEmits<{
  dataset: [v: Launch];
  back: [];
  edit: [];
  properties: [];
  batch: [];
  checked: [result: Diagnostic];
  credentials: [];
  toggle: [];
  remove: [];
  rollback: [v: Version];
  review: [v: Version];
}>();
const s = props.source;
const can = (k: string) => allowed(props.cat, "source:" + k);
const refInfo = props.dir.connections.find((c) => c.ref === s.ref);
const kind = engine(s, props.dir);
const draft = props.dir.mappingDrafts?.find((d) => d.source === s.id);
const binding = props.dir.bindings.find((x) => x.source === s.id);
const log = ref<Runs>(),
  current = ref<Column[]>(),
  view = ref("字段结构"),
  search = ref("");
const tabs = computed(() => [
  "字段结构",
  ...(can("preview") && can("inspect") && can("read") ? ["字段质量"] : []),
  ...(can("manage") ? ["下游影响"] : []),
  ...(props.runs ? ["发布版本", "运行记录"] : []),
]);
const columns = computed(() =>
  (current.value || binding?.columns || []).filter((c) =>
    c.name.toLowerCase().includes(search.value.trim().toLowerCase()),
  ),
);
const changes = computed(() =>
  current.value ? diff(binding?.columns, current.value) : [],
);
function target(column: string) {
  const k = props.dir.fields.find((k) => (binding?.mapping[k] || k) === column);
  return binding && k ? names[k] : "—";
}
async function logs() {
  log.value = await api<Runs>("sync-runs?source=" + encodeURIComponent(s.id));
}
onMounted(async () => {
  // 属性保存后目录先更新，等目录请求释放忙碌状态再取最新运行记录。
  if (!props.runs) return;
  await nextTick();
  await run(logs);
});
const accessible =
  kind !== "csv" && !s.paused && refInfo?.objects.includes(s.object);
const lastCheck = computed(() =>
  props.dir.diagnostics?.find(
    (r) => r.source === s.id && r.revision === s.revision,
  ),
);
async function test() {
  const result = await diagnose(s);
  emit("checked", result);
}
async function inspect() {
  current.value = undefined;
  current.value = await api("sources/metadata?withTypes=true", {
    ref: s.ref,
    object: s.object,
  });
}
</script>
<template>
  <button class="dc-link" @click="$emit('back')">
    <ArrowLeft :size="16" />返回连接列表
  </button>
  <div class="dc-heading">
    <div class="dc-line">
      <SourceIcon :kind="kind" />
      <div>
        <h1>{{ s.name }}</h1>
        <small
          >{{ typeName(kind) }} · v{{ s.revision
          }}{{ s.paused ? " · 已暂停" : "" }}</small
        >
      </div>
    </div>
    <div class="dc-actions">
      <button
        v-if="accessible && can('manage') && can('inspect') && can('test')"
        :disabled="busy"
        @click="$emit('batch')"
      >
        <Table2 :size="15" />添加同库表
      </button>
      <button
        v-if="canModel(cat) && !s.paused"
        :disabled="busy"
        @click="$emit('dataset', { id: s.id })"
      >
        创建数据集
      </button>
      <button v-if="can('manage')" :disabled="busy" @click="$emit('toggle')">
        <component :is="s.paused ? Play : Pause" :size="14" />{{
          s.paused ? "恢复" : "暂停"
        }}
      </button>
      <button
        v-if="can('manage') && log && !log.history.length && !dir.usage?.[s.id]"
        :disabled="busy"
        @click="$emit('remove')"
      >
        <Trash2 :size="15" />删除
      </button>
      <button
        v-if="can('manage') && !s.paused"
        class="primary"
        :disabled="busy"
        @click="$emit('edit')"
      >
        编辑与接入 <ChevronRight :size="15" />
      </button>
    </div>
  </div>
  <section class="dc-card dc-block">
    <div class="dc-tools">
      <h2><Database :size="17" />连接配置</h2>
      <div class="dc-actions">
        <button
          v-if="
            accessible &&
            refInfo?.endpoint &&
            can('test') &&
            can('inspect') &&
            can('manage')
          "
          :disabled="busy"
          @click="$emit('credentials')"
        >
          <KeyRound :size="15" />更新凭据
        </button>
        <button
          v-if="accessible && can('test')"
          :disabled="busy"
          @click="run(test)"
        >
          <Cable :size="16" />测试连接
        </button>
      </div>
    </div>
    <div class="dc-facts">
      <div>
        <small>数据来源</small
        >{{
          refInfo?.endpoint
            ? refInfo.endpoint.host + ":" + refInfo.endpoint.port
            : s.ref === "csv"
              ? "本地文件 · Excel / CSV"
              : s.ref
        }}
        <small v-if="refInfo?.endpoint"
          >{{ refInfo.endpoint.database }} · {{ refInfo.endpoint.user }}</small
        >
      </div>
      <div>
        <small>只读对象</small
        >{{ refInfo ? refInfo.schema + "." + s.object : "—" }}
      </div>
      <div><small>复核方式</small>{{ frequency(s.intervalMinutes) }}</div>
      <div><small>下次复核</small>{{ time(runs?.upcoming?.[s.id]) }}</div>
    </div>
    <SourceProperties
      :source="s"
      :card="dir.properties?.[s.id]"
      :manage="can('manage')"
      :directory="!!dir.contactSearch"
      @refresh="$emit('properties')"
    />
    <p
      v-if="lastCheck && can('test')"
      role="status"
      :class="lastCheck.code === 'OK' ? 'dc-ok' : 'dc-warn'"
    >
      上次诊断 · {{ time(lastCheck.checkedAt) }} · {{ lastCheck.elapsedMs }} ms
      ·
      {{
        lastCheck.code === "OK"
          ? "连接成功 · " + lastCheck.columns + " 个字段"
          : reasons[lastCheck.code][0] + " · " + reasons[lastCheck.code][1]
      }}
    </p>
    <p v-if="kind === 'csv'">
      文件内容不会保存在连接配置中，再次接入请重新上传。
    </p>
    <p v-else-if="!accessible && !s.paused" class="dc-warn">
      此数据库或对象已不在当前授权范围，请核对只读登记。
    </p>
    <p v-if="dir.usage?.[s.id]">
      已被通用数据集引用，解除引用前不能删除。
      <button class="dc-link" :disabled="busy" @click="view = '下游影响'">
        查看下游影响
      </button>
    </p>
    <p v-if="log?.history.length">
      已关联
      {{ log.history.length }} 个发布版本，不能删除连接。暂停不影响已发布快照。
    </p>
  </section>
  <section v-if="draft && !s.paused" class="dc-card dc-block">
    <div class="dc-tools">
      <h2>
        <Columns3 :size="17" />映射草稿 ·
        {{ Object.keys(draft.mapping).length }} / {{ dir.fields.length }}
      </h2>
      <button :disabled="busy" @click="$emit('edit')">
        继续映射 <ChevronRight :size="15" />
      </button>
    </div>
    <p>
      {{ time(draft.savedAt) }} 保存。{{
        kind === "csv" ? "重新上传 Excel 或 CSV" : "重新测试连接"
      }}，探查字段后选择「载入草稿」。修改配置或暂停连接会清除草稿。
    </p>
  </section>
  <section class="dc-card dc-block" v-if="log?.pending?.length && !s.paused">
    <h2>待发布批次</h2>
    <p>已通过对账。更改连接配置或暂停连接将使这些批次失效。</p>
    <div class="dc-tools" v-for="item in log.pending" :key="item.id">
      <code>{{ item.batch }}</code
      ><span
        >截止 {{ item.control.end }} · 共
        {{ item.control.previous.count + item.control.current.count }} 笔</span
      >
      <button :disabled="busy" @click="$emit('review', item)">
        查看对账单
      </button>
    </div>
  </section>
  <section class="dc-card">
    <div class="dc-tabs">
      <button
        v-for="title in tabs"
        :key="title"
        :aria-pressed="view === title"
        @click="view = title"
      >
        <component
          :is="
            title === '字段结构'
              ? Columns3
              : title === '字段质量'
                ? ListChecks
                : title === '下游影响'
                  ? GitFork
                  : title === '发布版本'
                    ? Database
                    : History
          "
          :size="15"
        />{{ title }}
      </button>
    </div>
    <template v-if="view === '字段结构'">
      <div class="dc-tools">
        <div>
          <b>{{ current ? "实时探查" : "最近发布的结构" }}</b
          ><small v-if="current && binding">{{
            changes.length ? changes.join("，") : "与上次发布的字段结构一致"
          }}</small>
        </div>
        <div class="dc-actions">
          <input
            v-if="current || binding"
            class="dc-filter"
            aria-label="搜索字段"
            placeholder="按字段名称查找"
            v-model="search"
          />
          <button
            v-if="accessible && can('inspect')"
            :disabled="busy"
            @click="run(inspect)"
          >
            重新探查
          </button>
        </div>
      </div>
      <div class="dc-scroll" v-if="columns.length">
        <table class="dc-table">
          <thead>
            <tr>
              <th>来源列</th>
              <th>类型</th>
              <th>主键</th>
              <th>上次发布映射</th>
              <th>字段说明</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="c in columns" :key="c.name">
              <td>
                <code>{{ c.name }}</code>
              </td>
              <td>{{ c.type }}</td>
              <td>{{ c.primary ? "是" : "—" }}</td>
              <td>{{ target(c.name) }}</td>
              <td>{{ c.description || "—" }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-else class="dc-empty">
        {{ search ? "没有匹配的字段" : "暂无已发布的字段结构" }}
      </div>
    </template>
    <SourceProfile
      v-else-if="view === '字段质量'"
      :key="s.id + '-' + s.revision"
      :source="s"
    />
    <SourceImpact
      v-else-if="view === '下游影响'"
      :dir="dir"
      :source="s"
      :current="current"
      :inspect="accessible && can('inspect') ? inspect : undefined"
      @dataset="$emit('dataset', $event)"
    />
    <template v-else-if="log && view === '运行记录'">
      <div class="dc-tools">
        <h2>最近 50 条记录</h2>
        <button :disabled="busy" @click="run(logs)">刷新记录</button>
      </div>
      <div class="dc-scroll">
        <table class="dc-table">
          <thead>
            <tr>
              <th>执行时间</th>
              <th>操作</th>
              <th>说明</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(v, i) in log.runs" :key="i">
              <td>{{ time(v.happened) }}</td>
              <td>
                <span class="dc-tag" :data-state="events[v.status]">{{
                  events[v.status] || v.status
                }}</span>
              </td>
              <td>
                {{ v.detail
                }}<small v-if="v.status === 'FAILED'">{{
                  actionHint(v.detail)
                }}</small>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="!log.runs.length" class="dc-empty">暂无运行记录</div>
    </template>
    <template v-else-if="log">
      <div class="dc-scroll" v-if="log.history.length">
        <table class="dc-table">
          <thead>
            <tr>
              <th>批次</th>
              <th>截止日（不含）</th>
              <th>两期笔数</th>
              <th>内容摘要</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="v in log.history" :key="v.id">
              <td>{{ v.batch }}</td>
              <td>{{ v.control.end }}</td>
              <td>{{ v.control.current.count + v.control.previous.count }}</td>
              <td>
                <code :title="v.digest">{{ v.digest.slice(0, 12) }}</code>
              </td>
              <td>
                <span
                  v-if="v.id === log.active?.id"
                  class="dc-tag"
                  data-state="已发布"
                  >使用中</span
                ><button
                  v-else-if="can('publish')"
                  class="dc-link"
                  :disabled="busy"
                  @click="$emit('rollback', v)"
                >
                  回退至此版</button
                ><span v-else>历史版本</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-else class="dc-empty">尚未发布数据集</div>
    </template>
    <button v-else-if="!busy" @click="run(logs)">重新加载记录</button>
  </section>
</template>
