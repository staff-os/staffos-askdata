
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import io.staffos.askdata.DatasetAppend.Entry;
import io.staffos.askdata.DatasetAppend.Receipt;
import io.staffos.askdata.DatasetModel.Group;
import io.staffos.askdata.DatasetModel.Snapshot;
import io.staffos.askdata.DatasetModel.Spec;
import io.staffos.askdata.DatasetModel.Summary;
import io.staffos.askdata.DatasetRelations.Match;
import io.staffos.askdata.Datasets.Checked;
import io.staffos.askdata.Datasets.Head;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.stream.IntStream;

/** 通过已发布版本识别被更正的批次，只有当前仍生效的追加记录可以替换。 */
final class DatasetCorrection {
	static final String KIND = "datasetCorrection";
	private final Store store;
	private final long tenant;
	private final Head head;

	DatasetCorrection(Store store, long tenant, Head head) {
		this.store = store;
		this.tenant = tenant;
		this.head = head;
	}

	private static Summary subtract(Summary full, Summary removed, List<Group> kept) {
		var blanks = new ArrayList<Integer>();
		for (int i = 0; i < full.blanks().size(); i++) {
			blanks.add(full.blanks().get(i) - removed.blanks().get(i));
		}
		var matches = new ArrayList<Match>();
		for (int i = 0; i < full.matches().size(); i++) {
			var a = full.matches().get(i);
			var b = removed.matches().get(i);
			conflict(a.source().equals(b.source()), "历史关联信息不一致，请整份替换");
			matches.add(new Match(a.source(), a.matched() - b.matched(), a.missing() - b.missing(), a.upstream() - b.upstream()));
		}
		var total = kept.stream().reduce(Group::merge).orElseThrow(() -> new IllegalStateException("缺少保留分组"));
		conflict(total.rows() == full.rows() - removed.rows(), "历史行数不一致，请整份替换");
		return new Summary(total.rows(), full.matched() - removed.matched(), kept.size(), blanks, total.values(), matches);
	}

	private static Snapshot without(Snapshot full, Snapshot removed) {
		var groups = new HashSet<>(removed.groups());
		var kept = full.groups().stream().filter(g -> !groups.remove(g)).toList();
		conflict(groups.isEmpty() && !kept.isEmpty(), "原批次与已发布数据不一致，请整份替换");
		return new Snapshot(subtract(full.summary(), removed.summary(), kept), kept);
	}

	private Snapshot version(int number) {
		return store.need(tenant, "datasetValues", head.id() + ":" + number, Snapshot.class);
	}

	private Snapshot original(Entry target, List<DatasetAppend> rules) {
		var snapshot = version(target.version());
		if (target.receipt().correction() == null && target.receipt().action() == null) {
			// 普通追加不会修改上版的任何分组，包含小数精度和空值。
			return without(snapshot, version(target.version() - 1));
		}
		var part = store.need(tenant, KIND, head.id() + ":" + target.version(), Part.class);
		rules.addAll(part.laterRules());
		return new Snapshot(part.summary(), part.positions().stream().map(snapshot.groups()::get).toList());
	}

	private static void protectLater(List<DatasetAppend> rules, Spec spec, Snapshot retained, Snapshot old, Snapshot batch) {
		for (var rule : rules) {
			var columns = rule.positions(spec);
			var added = rule.partitions(batch, columns, "更正文件");
			added.removeAll(rule.partitions(old, columns, "原批次"));
			if (!added.isEmpty()) {
				var used = rule.partitions(retained, columns, "其他批次");
				check(added.stream().noneMatch(used::contains), "更正文件与后续批次的防重规则冲突，请核对其他批次");
			}
		}
	}

	private Snapshot restore(Entry target, Snapshot current, Snapshot batch, DatasetSchema schema, Spec spec, List<Entry> later) {
		if (target.version() == head.version()) {
			return version(target.version() - 1);
		}
		// 补录可能用了另一组防重键，既要守住原批范围，也不能破坏后续批次的规则。
		for (var entry : later) {
			var rule = entry.receipt().rule();
			var keys = rule.positions(spec);
			var taken = rule.partitions(original(entry, new ArrayList<>()), keys, "后续批次");
			check(rule.partitions(batch, keys, "恢复批次").stream().noneMatch(taken::contains), "与后续批次的防重范围重叠，未恢复");
		}
		var incoming = new Checked(batch, schema, List.of(), false, List.of(), List.of(), null, null, null, null);
		return target.receipt().rule().merge(head, current, spec, incoming).snapshot();
	}

	Checked change(Action action, Spec spec, Snapshot current) {
		check(action.removal() || "restore".equals(action.kind()), "请选择移除或恢复");
		var old = head.spec();
		check(spec.equals(new Spec(head.id(), head.version(), old.name(), old.main(), old.lookup(), old.strict(), old.fields(), old.readers(), old.links(),
			old.calculations(), old.quality())), "操作批次不能同时修改数据集定义");
		var prior = DatasetSchema.current(store, tenant, head);
		conflict(prior != null, "缺少已发布字段类型，请整份替换");
		var schema = new DatasetSchema(spec.version() + 1, prior.types());
		var entries = DatasetAppend.recent(store, tenant, Long.parseLong(head.owner()), head);
		int number = action.version();
		var target = entries.stream().filter(e -> e.version() == number && (action.removal() ? e.editable() : e.restorable())).findFirst().orElse(null);
		conflict(target != null, "目标批次已失效或不在最近 20 次更新内，请刷新记录");
		var later = entries.stream().filter(e -> e.version() > number && e.editable()).toList();
		var rules = new ArrayList<DatasetAppend>();
		later.forEach(e -> rules.add(e.receipt().rule()));
		Snapshot batch;
		Snapshot result;
		List<Integer> positions = List.of();
		if (action.removal()) {
			batch = original(target, rules);
			result = without(current, batch);
		} else {
			batch = without(version(number - 1), version(number));
			rules.addAll(store.need(tenant, KIND, head.id() + ":" + number, Part.class).laterRules());
			result = restore(target, current, batch, schema, spec, later);
			positions = positions(batch, result);
		}
		var source = target.receipt();
		var receipt = new Receipt(source.rule(), source.rows(), source.partitions(), null, action);
		return new Checked(result, schema, List.of(), false, List.of(), List.of(), null, receipt, null,
			new Part(batch.summary(), positions, rules.stream().distinct().toList()));
	}

	private static List<Integer> positions(Snapshot batch, Snapshot result) {
		var groups = new HashSet<>(batch.groups());
		return IntStream.range(0, result.groups().size()).filter(i -> groups.contains(result.groups().get(i))).boxed().toList();
	}

	Checked replace(int number, DatasetAppend rule, Snapshot current, Spec spec, Checked incoming) {
		var entries = DatasetAppend.recent(store, tenant, Long.parseLong(head.owner()), head);
		var target = entries.stream().filter(e -> e.version() == number && e.editable()).findFirst().orElse(null);
		conflict(target != null, "目标批次已失效或不在最近 20 次更新内，请刷新记录");
		check(rule.equals(target.receipt().rule()), "更正必须沿用原批次的防重规则");
		// 即使前一次更正已经成为新的版本，仍须保留此前生效的其他防重规则。
		var later = new ArrayList<DatasetAppend>();
		var old = original(target, later);
		entries.stream().filter(e -> e.version() > number && e.editable()).forEach(e -> later.add(e.receipt().rule()));
		var rules = later.stream().distinct().toList();
		var batch = incoming.snapshot();
		var retained = without(current, old);
		var columns = rule.positions(spec);
		var expected = rule.partitions(old, columns, "原批次");
		var received = rule.partitions(batch, columns, "更正文件");
		long overlap = received.stream().filter(expected::contains).count();
		check(expected.equals(received), "防重范围不一致，缺少 " + (expected.size() - overlap) + " 组，多出 " + (received.size() - overlap) + " 组。请上传该批全部正确数据");
		protectLater(rules, spec, retained, old, batch);
		var merged = rule.merge(head, retained, spec, incoming);
		var positions = positions(batch, merged.snapshot());
		var first = old.summary().totals().isEmpty() ? null : old.summary().totals().get(0).result("sum");
		var receipt = new Receipt(rule, batch.summary().rows(), expected.size(), new Change(number, old.summary().rows(), first), null);
		return new Checked(merged.snapshot(), merged.schema(), merged.changes(), false, merged.missingFields(), merged.sourceChanges(), merged.transfer(),
			receipt, batch.summary(), new Part(batch.summary(), positions, rules));
	}

	record Action(String kind, int version) {
        boolean removal() {
            return "remove".equals(kind);
        }
    }

	record Change(int version, int rows, String firstTotal) {
	}

	record Part(Summary summary, List<Integer> positions, List<DatasetAppend> laterRules) {
	}
}
