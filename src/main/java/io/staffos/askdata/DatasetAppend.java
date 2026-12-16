package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import io.staffos.askdata.DatasetModel.Field;
import io.staffos.askdata.DatasetModel.Group;
import io.staffos.askdata.DatasetModel.Snapshot;
import io.staffos.askdata.DatasetModel.Spec;
import io.staffos.askdata.DatasetModel.Stat;
import io.staffos.askdata.DatasetModel.Summary;
import io.staffos.askdata.DatasetRelations.Match;
import io.staffos.askdata.Datasets.Checked;
import io.staffos.askdata.Datasets.Head;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 仅追加防重键与历史互斥的文件批次。历史保留发布时的关联结果。 */
record DatasetAppend(List<String> keys, String mode) {
    static List<Entry> recent(Store store, long tenant, long user, Head head) {
        // 版本号是非补零的十进制后缀，先按长度排，再按字符串排。
        var history = store.db.query("SELECT content FROM asset WHERE tenant=? AND owner_id=? AND kind='datasetVersion' AND id LIKE ? ORDER BY LENGTH(id) DESC,id DESC LIMIT 20",
            (r, i) -> {
                var h = store.json.readValue(r.getString(1), Head.class);
                return new Entry(h.version(), h.time(), h.active(), h.summary().rows(), h.receipt(), false, null, false, null, null);
            }, tenant, user, head.id() + ":%");
        var entries = new ArrayList<Entry>();
        var replaced = new HashMap<Integer, Integer>();
        var removed = new HashMap<Integer, Integer>();
        var restored = new HashMap<Integer, Integer>();
        boolean open = head.active();
        for (var e : history) {
            open = open && e.active() && e.receipt() != null;
            var next = replaced.get(e.version());
            var action = e.receipt() == null ? null : e.receipt().action();
            boolean removal = action != null && action.removal();
            var drop = removed.get(e.version());
            var undo = restored.get(e.version());
            entries.add(new Entry(e.version(), e.time(), e.active(), e.rows(), e.receipt(), open && !removal && next == null && drop == null, next,
                open && removal && undo == null, drop, undo));
            if (action != null) {
                (removal ? removed : restored).put(action.version(), e.version());
            }
            if (e.receipt() != null && e.receipt().correction() != null) {
                replaced.put(e.receipt().correction().version(), e.version());
            }
        }
        return entries;
    }

    List<Integer> positions(Spec spec) {
        check("unique".equals(mode) || "partition".equals(mode), "请选择整批防重或逐行唯一");
        check(keys != null && !keys.isEmpty() && keys.size() <= 4 && new HashSet<>(keys).size() == keys.size(), "请选择 1 到 4 个不同的防重维度");
        var relations = new DatasetRelations(spec);
        var permitted = spec.fields().stream().filter(f -> !f.numeric() && !"input".equals(f.role()) && relations.origin(f).equals(spec.main().source()))
            .map(Field::label).toList();
        check(permitted.containsAll(keys), "防重仅可使用已发布的主表维度");
        var dimensions = spec.outputs().stream().filter(f -> !f.numeric()).map(Field::label).toList();
        return keys.stream().map(dimensions::indexOf).toList();
    }

    Set<List<String>> partitions(Snapshot data, List<Integer> positions, String batch) {
        Set<List<String>> result = new HashSet<>();
        for (Group g : data.groups()) {
            var key = positions.stream().map(g.dimensions()::get).toList();
            check(!key.contains(null), batch + "防重维度存在空值，请更换维度或整份替换");
            boolean fresh = result.add(key);
            check(!"unique".equals(mode) || fresh && g.rows() == 1, batch + "存在重复记录，所选维度无法逐行唯一识别");
        }
        return result;
    }

    private static List<Match> matches(Summary a, Summary b) {
        List<Match> result = new ArrayList<>();
        for (int i = 0; i < b.matches().size(); i++) {
            var left = a.matches().get(i);
            var right = b.matches().get(i);
            check(left.source().equals(right.source()), "关联顺序变化，请整份替换");
            result.add(new Match(left.source(), left.matched()+right.matched(), left.missing()+right.missing(), left.upstream()+right.upstream()));
        }
        return result;
    }

    private static Summary combine(Summary a, Summary b) {
        check(a.rows()+b.rows() <= Connections.LIMIT, "追加后超过 10000 行，请缩小范围或按月汇总");
        check(a.groups()+b.groups() <= 2000, "追加后超过 2000 组，请减少分组");
        List<Integer> blanks = new ArrayList<>();
        for (int i = 0; i < b.blanks().size(); i++) {
            blanks.add(a.blanks().get(i)+b.blanks().get(i));
        }
        List<Stat> totals = new ArrayList<>();
        for (int i = 0; i < b.totals().size(); i++) {
            totals.add(a.totals().get(i).combine(b.totals().get(i)));
        }
        return new Summary(a.rows()+b.rows(),a.matched()+b.matched(),a.groups()+b.groups(),blanks,totals,matches(a,b));
    }

    static void sameDefinition(Head prior, Spec spec, Checked incoming) {
        var old = prior.spec();
        check(!incoming.missingBaseline() && DatasetDelta.reason(prior, spec, incoming).isEmpty() && old.fields().equals(spec.fields())
            && spec.readers().equals(old.readers()) && spec.name().equals(old.name()), "追加必须沿用原字段、关联、类型、计算和授权，请重新打开或整份替换");
    }

    Checked merge(Head prior, Snapshot before, Spec spec, Checked incoming) {
        var columns = positions(spec);
        var existing = partitions(before, columns, "上版");
        var added = partitions(incoming.snapshot(), columns, "本批");
        long overlap = added.stream().filter(existing::contains).count();
        check(overlap == 0, "有 " + overlap + " 组与上版重叠，未追加。请移除重复记录或整份替换");
        Summary part = incoming.snapshot().summary();
        var total = combine(before.summary(), part);
        var groups = new ArrayList<>(before.groups());
        groups.addAll(incoming.snapshot().groups());
        var result = DatasetModel.ordered(total, groups);
        return new Checked(result, incoming.schema(), incoming.changes(), false, incoming.missingFields(), incoming.sourceChanges(), incoming.transfer(),
            new Receipt(this, part.rows(), added.size(), null, null), part, null);
    }

    record Receipt(DatasetAppend rule, int rows, int partitions, DatasetCorrection.Change correction, DatasetCorrection.Action action) {
    }

    record History(String id, int version) {
    }

    record Entry(int version, Instant time, boolean active, int rows, Receipt receipt, boolean editable, Integer replacedBy, boolean restorable, Integer removedBy, Integer restoredBy) {
    }
}
