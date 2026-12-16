
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;

import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.DatasetModel.Snapshot;
import io.staffos.askdata.DatasetScope.Filter;
import io.staffos.askdata.DatasetScope.IndicatorScope;
import io.staffos.askdata.DatasetScope.Rule;
import io.staffos.askdata.DatasetScope.State;
import io.staffos.askdata.Datasets.Attribute;
import io.staffos.askdata.Datasets.Head;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** 旧规则作为整体转换并全部停用，防止先启用组织时遗漏个人限制。 */
final class GrantTransfer {
	private final Request input;
	private final Map<String, List<String>> values;
	private final List<String> hidden;
	private final List<String> indicators;

	private GrantTransfer(Request input, Map<String, List<String>> values, List<String> hidden, List<String> indicators) {
		this.input = input;
		this.values = values;
		this.hidden = hidden;
		this.indicators = indicators;
	}

	static Source source(Store store, Actor actor, Head head) {
		if (head.version() < 2 || !actor.has("access:manage") || !head.spec().readers().isEmpty()) {
			return null;
		}
		var previous = store.get(actor.tenant(), DatasetScope.KIND, head.id(), State.class);
		if (previous == null || previous.version() >= head.version() || previous.rules().isEmpty()) {
			return null;
		}
		// 撤回时不生成快照，禁止跨过最近的撤回版本复制规则。
		String key = head.id() + ":" + previous.version();
		var keys = store.db.queryForList(
			"SELECT v.id FROM asset v LEFT JOIN asset s ON s.tenant=v.tenant AND s.id=v.id AND s.kind='datasetValues' "
				+ "WHERE v.tenant=? AND v.kind='datasetVersion' AND v.id LIKE ? AND (v.id=? OR s.id IS NULL) ORDER BY LENGTH(v.id) DESC,v.id DESC LIMIT 1",
			String.class, actor.tenant(), head.id() + ":%", key);
		if (keys.isEmpty() || !key.equals(keys.get(0))) {
			return null;
		}
		var h = store.need(actor.tenant(), "datasetVersion", key, Head.class);
		if (!h.active() || !h.owner().equals(head.owner()) || !h.id().equals(head.id())) {
			return null;
		}
		var fields = h.spec().outputs().stream().map(f -> new Attribute(f.label(), f.role(), f.op())).toList();
		var codes = DatasetIndicators.registered(store, actor, h).items().stream().map(p -> p.rule().code()).toList();
		return new Source(previous.version(), fields, previous.rules(), codes);
	}

	static Report preview(Store store, Actor actor, Head head, Request request, Snapshot data, Map<String, List<String>> options) {
		var source = source(store, actor, head);
		conflict(source != null && request.sourceVersion() == source.version(), "没有可续接的旧版授权或本版已配置授权");
		var fields = head.spec().outputs();
		var mapping = request.mapping();
		check(mapping != null && mapping.size() == source.fields().size() && request.values() != null, "请逐项核对原字段和行条件值");
		var targets = new HashSet<String>();
		for (var field : source.fields()) {
			String label = mapping.get(field.label());
			if (!"@drop".equals(label)) {
				check(fields.stream().anyMatch(f -> f.label().equals(label) && f.role().equals(field.role())), "请为「" + field.label() + "」选择同角色字段");
				check(targets.add(label), "不同的旧字段不能映射到同一字段");
			}
		}
		var hidden = fields.stream().map(DatasetModel.Field::label).filter(s -> !targets.contains(s)).toList();
		var registry = DatasetIndicators.registered(store, actor, head);
		var codes = registry.items().stream().map(p -> p.rule().code()).filter(source.codes()::contains).toList();
		var transfer = new GrantTransfer(request, options, hidden, codes);
		var dimensions = fields.stream().filter(f -> !f.numeric()).map(DatasetModel.Field::label).toList();
		var entries = new ArrayList<Entry>();
		for (var old : source.rules()) {
			Rule next = transfer.convert(old);
			DatasetPolicies.validate(head, next, options);
			var groups = new RowGroups(next, dimensions);
			int rows = data.groups().stream().filter(groups::matches).mapToInt(g -> g.rows()).sum();
			entries.add(new Entry(next, rows));
		}
		var rules = entries.stream().map(Entry::rule).toList();
		check(rules.size() <= 200 && store.json.writeValueAsString(rules).length() <= 2000000, "转换后规则过多，请收窄授权配置");
		var stamp = Store.hash(store.json.writeValueAsString(List.of(actor.tenant(), actor.uid(), actor.version(), head.id(), head.digest(), head.version(),
			request.base(), source.version(), new java.util.TreeMap<>(mapping), request.values(), registry.id(), entries)));
		return new Report(entries, hidden, stamp);
	}

	private List<Filter> translate(List<Filter> filters) {
		var next = new ArrayList<Filter>();
		for (var row : filters) {
			String label = input.mapping().get(row.field());
			var allowed = values.get(label);
			check(allowed != null, "行条件字段「" + row.field() + "」不可移除");
			var replacements = input.values().getOrDefault(row.field(), Map.of());
			check(replacements != null, "请核对替换值");
			var selected = row.values().stream().map(v -> allowed.contains(v) ? v : replacements.get(v)).toList();
			check(selected.stream().allMatch(v -> v != null && allowed.contains(v)), "请为「" + row.field() + "」中失效的授权值选择本版有效值");
			next.add(new Filter(label, selected));
		}
		return next;
	}

	private List<String> columns(List<String> old) {
		return old.stream().map(input.mapping()::get).filter(v -> !"@drop".equals(v)).toList();
	}

	private Rule convert(Rule old) {
		var restricted = new ArrayList<>(hidden);
		restricted.addAll(columns(old.hidden()));
		var selected = indicators.stream().filter(code -> !old.restricted() || old.indicatorScope().codes().contains(code)).toList();
		var alternatives = old.alternatives() == null ? null : old.alternatives().stream().map(this::translate).toList();
		return new Rule(old.subject(), false, old.expiresAt(), translate(old.rows()), restricted, columns(old.masked()), new IndicatorScope(false, selected),
			alternatives);
	}

	record Source(int version, List<Attribute> fields, List<Rule> rules, List<String> codes) {
	}

	record Request(int version, String base, int sourceVersion, Map<String, String> mapping, Map<String, Map<String, String>> values, String stamp) {
	}

	record Entry(Rule rule, int matched) {
	}

	record Report(List<Entry> entries, List<String> hidden, String stamp) {
	}
}
