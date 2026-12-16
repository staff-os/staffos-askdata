
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import io.staffos.askdata.DatasetBoards.Tile;
import io.staffos.askdata.DatasetModel.Group;
import io.staffos.askdata.Definitions.Condition;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** 基于当前读者的授权分组计算级联控件。保留各组件原口径，不能用全局条件覆盖组件预设。 */
final class BoardCascade {
	private final List<String> dimensions;
	private final Input input;
	private final Map<String, DialogueFilter> selected;
	final Map<String, TreeSet<String>> controls = new LinkedHashMap<>();
	final Map<String, Guide> guides = new LinkedHashMap<>();

	BoardCascade(List<String> dimensions, Input input, Map<String, DialogueFilter> selected, Map<String, TreeSet<String>> common, DialogueParser parser) {
		this.dimensions = dimensions;
		this.input = input;
		this.selected = selected;
		check("path".equals(input.mode()) || "mutual".equals(input.mode()), "请选择有效的联动模式");
		common.forEach((field, values) -> {
			controls.put(field, new TreeSet<>(values));
			var parents = parents(field);
			String role = parser.role(field);
			guides.put(field, new Guide(parents, new java.util.ArrayList<>(), new java.util.ArrayList<>(), DialogueDates.temporal(role) ? role : null));
		});
	}

	private List<String> parents(String field) {
		int index = input.order().indexOf(field);
		if ("path".equals(input.mode()) && index >= 0) {
			return input.order().subList(0, index);
		}
		return input.order().stream().filter(name -> !name.equals(field)).toList();
	}

	void include(Tile tile, List<Group> rows, IndicatorMath.Plan plan) {
		var query = tile.intent().query();
		var presets = tile.intent().filters();
		var fixed = query.conditions();
		var range = plan == null ? null : plan.rule().scope();
		var eligible = rows.stream().filter(row -> presets.stream().allMatch(c -> c.accepts(row.dimensions().get(dimensions.indexOf(c.field()))))
			&& matches(row, fixed) && (range == null || range.matches(dimensions, row))).toList();
		for (var entry : controls.entrySet()) {
			String field = entry.getKey();
			var guide = guides.get(field);
			var names = new HashSet<>(guide.parents());
			presets.forEach(c -> names.add(c.field()));
			names.add(field);
			if (names.size() > 4) {
				guide.full().add(tile.title());
				entry.getValue().clear();
				continue;
			}
			var filters = guide.parents().stream().map(selected::get).toList();
			// 其他维度可能使已选项暂时无匹配，但不能借此混入预设或权限之外的值。
			var choice = selected.get(field);
			if (choice != null && choice.also() != null) {
				var possible = candidates(eligible, List.of(), dimensions.indexOf(field));
				check(choice.values().allMatch(possible::contains), "多选范围与组件「" + tile.title() + "」不兼容");
			}
			var candidates = candidates(eligible, filters, dimensions.indexOf(field));
			if ((!fixed.isEmpty() || !presets.isEmpty() || range != null) && !candidates.containsAll(candidates(rows, filters, dimensions.indexOf(field)))) {
				guide.restricted().add(tile.title());
			}
			entry.getValue().retainAll(candidates);
		}
	}

	private boolean matches(Group row, List<Condition> conditions) {
		for (var c : conditions) {
			if (!c.includes(row.dimensions().get(dimensions.indexOf(c.field())))) {
				return false;
			}
		}
		return true;
	}

	private Set<String> candidates(List<Group> rows, List<DialogueFilter> filters, int index) {
		var options = new HashSet<String>();
		for (var row : rows) {
			if (filters.stream().allMatch(f -> f.accepts(row.dimensions().get(dimensions.indexOf(f.field()))))) {
				options.add(row.dimensions().get(index));
			}
		}
		return options;
	}

	void validate() {
		selected.forEach((name, value) -> check(controls.get(name).stream().anyMatch(value::accepts), "当前条件没有各组件共同可用的取值，请调整筛选"));
	}

	static Map<String, DialogueFilter> selections(Map<String, String> first, Input input, Map<String, TreeSet<String>> common, DialogueParser parser) {
		check(first.size() <= 4, "最多选择四个联动维度");
		var extra = input == null || input.also() == null ? Map.<String, List<String>> of() : input.also();
		check(first.keySet().containsAll(extra.keySet()) && extra.values().stream().allMatch(v -> v != null && !v.isEmpty()), "请核对多选维度及附加值");
		var ends = input == null || input.through() == null ? Map.<String, String> of() : input.through();
		check(first.keySet().containsAll(ends.keySet()) && ends.values().stream().allMatch(java.util.Objects::nonNull), "请核对区间的起止字段");
		var selected = new LinkedHashMap<String, DialogueFilter>();
		first.forEach((field, value) -> {
			var filter = new DialogueFilter(field, value, extra.get(field), false, ends.get(field));
			filter.validate();
			check(common.containsKey(field), "请选择共同可用的筛选维度");
			if (filter.through() != null) {
				DialogueDates.validate(parser.role(field), filter);
			} else {
				check(filter.values().allMatch(common.get(field)::contains), "请选择共同可用的筛选值");
			}
			selected.put(field, filter);
		});
		if (input == null) {
			return selected;
		}
		// JSON 对象不保证键顺序。继续问数时也要按用户选择的联动路径重放。
		check(input.order() != null && input.order().size() == selected.size() && new HashSet<>(input.order()).equals(selected.keySet()), "联动路径与筛选条件不一致");
		var ordered = new LinkedHashMap<String, DialogueFilter>();
		input.order().forEach(key -> ordered.put(key, selected.get(key)));
		return ordered;
	}

	record Input(String mode, List<String> order, Map<String, List<String>> also, Map<String, String> through) {
        Input(String mode, List<String> order, Map<String, List<String>> also) {
            this(mode, order, also, null);
        }

        Input(String mode, List<String> order) {
            this(mode, order, null);
        }
	}

	record Guide(List<String> parents, List<String> restricted, List<String> full, String temporal) {
	}
}
