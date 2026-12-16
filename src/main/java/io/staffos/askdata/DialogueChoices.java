
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;

import io.staffos.askdata.DatasetModel.Group;
import io.staffos.askdata.Definitions.Condition;
import io.staffos.askdata.DialogueParser.Intent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.TreeMap;

/** 在本次问数可用的快照内选值。只返回一个维度的一页值，不访问源库。 */
final class DialogueChoices {
	private static final int SIZE = 20;
	private final List<String> dimensions;
	private final List<String> fields;
	private final List<Group> groups;
	private final List<Condition> fixed;
	private final Intent intent;
	private final Input input;
	private final DialogueParser parser;

	DialogueChoices(Datasets.Frame frame, DialogueParser parser, Intent base, Input input) {
		this.input = input;
		this.parser = parser;
		var query = base.query();
		fixed = query.conditions();
		dimensions = frame.scope().view.spec().outputs().stream().filter(f -> !f.numeric()).map(DatasetModel.Field::label).toList();
		var metric = frame.registry().items().stream().filter(p -> p.rule().name().equals(query.measure())).findFirst().orElse(null);
		fields = dimensions.stream().filter(frame.scope()::plain).filter(k -> metric == null || metric.rule().axes().contains(k))
			.filter(k -> fixed.stream().noneMatch(c -> c.also() == null && k.equals(c.field()))).toList();
		var range = metric == null ? null : metric.rule().scope();
		// 锁定口径与用户可改条件分开，计算同维度候选时只放开后者。
		groups = parser.narrow(new Intent(query, List.of()), metric).groups().stream().filter(
			g -> fixed.stream().allMatch(c -> c.includes(g.dimensions().get(dimensions.indexOf(c.field())))) && (range == null || range.matches(dimensions, g)))
			.toList();
		var requested = input.filters() == null ? base.filters() : input.filters();
		check(requested.size() <= 4, "最多同时设置四个筛选维度");
		var selected = new ArrayList<DialogueFilter>();
		for (var c : requested) {
			check(c != null, "请选择完整的维度和筛选值");
			c.validate();
			if (input.filters() == null && fixed.stream().anyMatch(c::same)) {
				continue;
			}
			int index = dimensions.indexOf(c.field());
			check(fields.contains(c.field())
				&& (c.through() != null || c.values().allMatch(v -> groups.stream().anyMatch(g -> v.equals(g.dimensions().get(index))))), "筛选条件在当前口径下不可用");
			check(selected.stream().noneMatch(old -> old.field().equals(c.field())), "同一维度请合并为一组");
			selected.add(c);
		}
		intent = new Intent(query, selected, base.rank());
		parser.narrow(intent, metric);
	}

	Intent applied() {
		check(input.filters() != null, "请提交完整的筛选条件");
		return intent;
	}

	private boolean matches(Group group, List<DialogueFilter> filters, String skip) {
		return filters.stream().allMatch(c -> c.field().equals(skip) || c.accepts(group.dimensions().get(dimensions.indexOf(c.field()))));
	}

	Page page() {
		var field = Objects.toString(input.field(), "");
		String active = field.isEmpty() ? fields.stream().findFirst().orElse("") : field;
		check(active.isEmpty() || fields.contains(active), "该维度不可筛选");
		String keyword = Objects.toString(input.keyword(), "").strip().toLowerCase(Locale.ROOT);
		int page = input.page() == null ? 1 : input.page();
		check(page > 0 && keyword.length() <= 120, "请检查关键词和页码");
		var counts = new TreeMap<String, Integer>();
		int index = dimensions.indexOf(active);
		int matched = 0;
		String earliest = null;
		String latest = null;
		String role = parser.role(active);
		boolean temporal = DialogueDates.temporal(role);
		for (var group : groups) {
			if (matches(group, intent.filters(), "")) {
				matched += group.rows();
			}
			if (index >= 0 && matches(group, intent.filters(), active)) {
				String value = group.dimensions().get(index);
				if (value == null || value.isBlank()) {
					continue;
				}
				if (temporal) {
					if (earliest == null || value.compareTo(earliest) < 0) {
						earliest = value;
					}
					if (latest == null || value.compareTo(latest) > 0) {
						latest = value;
					}
				}
				if (value.toLowerCase(Locale.ROOT).contains(keyword)) {
					counts.merge(value, group.rows(), Integer::sum);
				}
			}
		}
		var items = counts.entrySet().stream().skip((page - 1L) * SIZE).limit(SIZE).map(e -> new Item(e.getKey(), e.getValue())).toList();
		return new Page(intent, fixed, fields, active, matched, items, counts.size(), page, page * (long) SIZE < counts.size(),
			temporal ? new DialogueDates.Calendar(role, earliest, latest) : null);
	}

	record Input(List<DialogueFilter> filters, String field, String keyword, Integer page) {
	}

	record Item(String value, int rows) {
	}

	record Page(Intent intent, List<Condition> fixed, List<String> fields, String field, int matched, List<Item> items, int total, int page, boolean more,
		DialogueDates.Calendar calendar) {
	}
}
