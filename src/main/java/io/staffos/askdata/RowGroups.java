
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;

import io.staffos.askdata.DatasetModel.Group;
import io.staffos.askdata.DatasetModel.Snapshot;
import io.staffos.askdata.DatasetScope.Filter;
import io.staffos.askdata.DatasetScope.Rule;
import io.staffos.askdata.Definitions.Condition;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 每个主体一套条件组。先按原始维度匹配，再脱敏和聚合。 */
final class RowGroups {
	private final List<Map<String, Set<String>>> groups;
	private final List<String> dimensions;

	RowGroups(Rule rule, List<String> dimensions) {
		this.dimensions = dimensions;
		groups = new ArrayList<>();
		for (var group : branches(rule)) {
			var index = new HashMap<String, Set<String>>();
			for (var f : group) {
				index.put(f.field(), Set.copyOf(f.values()));
			}
			groups.add(index);
		}
	}

	private static List<List<Filter>> branches(Rule r) {
		var result = new ArrayList<List<Filter>>();
		result.add(r.rows());
		if (r.alternatives() != null) {
			result.addAll(r.alternatives());
		}
		return result;
	}

	static void validate(Rule rule, Map<String, List<String>> options) {
		check(rule.alternatives() == null || rule.alternatives().size() < 8, "行权限最多设置 8 个条件组");
		var all = branches(rule);
		var seen = new HashSet<Map<String, Set<String>>>();
		var allowed = new HashMap<String, Set<String>>();
		for (int i = 0; i < all.size(); i++) {
			var group = all.get(i);
			var label = "条件组 " + (i + 1) + "：";
			check(group != null && group.size() <= options.size() && (all.size() == 1 || !group.isEmpty()), label + "请配置有效条件，不能保留空组");
			var index = new HashMap<String, Set<String>>();
			for (var f : group) {
				check(f != null && options.containsKey(f.field()) && !index.containsKey(f.field()), label + "请选择有效维度，每组内不能重复");
				var values = allowed.computeIfAbsent(f.field(), k -> Set.copyOf(options.get(k)));
				check(f.values() != null && !f.values().isEmpty() && f.values().size() <= values.size()
					&& f.values().stream().allMatch(v -> v != null && values.contains(v)), label + "请为「" + f.field() + "」选择有效值");
				var selected = Set.copyOf(f.values());
				check(selected.size() == f.values().size(), label + "选值不能重复");
				index.put(f.field(), selected);
			}
			check(seen.add(index), label + "与已有条件组重复");
		}
	}

	private boolean matches(Map<String, Set<String>> group, Group row) {
		for (var entry : group.entrySet()) {
			int index = dimensions.indexOf(entry.getKey());
			var value = index < 0 ? null : row.dimensions().get(index);
			if (value == null || !entry.getValue().contains(value)) {
				return false;
			}
		}
		return true;
	}

	boolean matches(Group row) {
		for (var group : groups) {
			if (matches(group, row)) {
				return true;
			}
		}
		return false;
	}

	private static boolean permits(Map<String, Set<String>> group, Condition c) {
		var values = group.get(c.field());
		return values == null || values.contains(c.value());
	}

	boolean allows(List<Condition> fixed) {
		// 每个组合都须有完整覆盖它的授权组。最多八组，相同可用组集合只保留一次。
		Set<Integer> possible = Set.of((1 << groups.size()) - 1);
		for (var condition : fixed) {
			var next = new HashSet<Integer>();
			for (String value : condition.values()) {
				int allowed = 0;
				for (int i = 0; i < groups.size(); i++) {
					var values = groups.get(i).get(condition.field());
					if (values == null || values.contains(value)) {
						allowed |= 1 << i;
					}
				}
				for (int mask : possible) {
					if ((mask & allowed) == 0) {
						return false;
					}
					next.add(mask & allowed);
				}
			}
			possible = next;
		}
		return true;
	}

	boolean allows(MetricFilter filter) {
		// 既不能通过“或”暴露未授权值，也不能把两个分支中的值拼成无权访问的组合。
		return filter.visible(c -> groups.stream().anyMatch(g -> permits(g, c))) && groups.stream().anyMatch(g -> filter.test(c -> permits(g, c)));
	}

	List<Count> counts(Snapshot data, RowGroups counterpart, int minimum) {
		int[] hits = new int[groups.size()];
		int[] added = new int[groups.size()];
		for (var row : data.groups()) {
			if (row.rows() < minimum || counterpart != null && !counterpart.matches(row)) {
				continue;
			}
			boolean included = false;
			for (int i = 0; i < groups.size(); i++) {
				if (matches(groups.get(i), row)) {
					hits[i] += row.rows();
					if (!included) {
						added[i] += row.rows();
						included = true;
					}
				}
			}
		}
		var result = new ArrayList<Count>();
		for (int i = 0; i < groups.size(); i++) {
			result.add(new Count(hits[i], added[i]));
		}
		return result;
	}

	record Count(int matched, int added) {
	}
}
