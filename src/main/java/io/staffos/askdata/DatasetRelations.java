
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import io.staffos.askdata.Connections.Table;
import io.staffos.askdata.DatasetModel.Field;
import io.staffos.askdata.DatasetModel.Relation;
import io.staffos.askdata.DatasetModel.Spec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 每个上游先于下游求值。档案索引每个组合键只允许有一行。 */
final class DatasetRelations {
	private final Spec spec;
	private final List<Link> links;
	private final Map<String, Relation> sources = new LinkedHashMap<>();

	DatasetRelations(Spec spec) {
		this.spec = spec;
		check(spec.main() != null && spec.main().source() != null && !spec.main().source().isBlank(), "请选择主表连接");
		sources.put(spec.main().source(), spec.main());
		check(spec.links() == null || spec.lookup() == null, "不能混用两种关联配置");
		if (spec.links() != null) {
			links = spec.links();
		} else if (spec.lookup() != null) {
			var pair = new Pair(spec.main().key(), spec.lookup().key());
			links = List.of(new Link(spec.main().source(), spec.lookup(), List.of(pair), spec.strict()));
		} else {
			links = List.of();
		}
		check(links.size() <= 5, "最多关联 5 张档案表");
		for (var link : links) {
			check(link != null && link.table() != null && sources.containsKey(link.parent()), "上游必须是主表或此前已配置的档案表");
			String id = link.table().source();
			check(id != null && !id.isBlank() && sources.putIfAbsent(id, link.table()) == null, "请为每张表选择不同的连接");
			check(link.pairs() != null && !link.pairs().isEmpty() && link.pairs().size() <= 3, "每条关系需要 1 到 3 对关联键");
			var left = new HashSet<String>();
			var right = new HashSet<String>();
			for (var pair : link.pairs()) {
				check(pair != null && left.add(pair.left()) && right.add(pair.right()), "同一条关系中的关联键不能重复");
				businessColumn(sources.get(link.parent()), pair.left());
				businessColumn(link.table(), pair.right());
			}
		}
	}

	Map<String, Relation> sources() {
		return sources;
	}

	// 同一连接修订后，按旧业务名逐项核对。即使数据合计未变，也要说明哪些字段未带入。
	List<Revision> revisions(Spec previous) {
		List<Revision> result = new ArrayList<>();
		if (previous == null) {
			return result;
		}
		var old = new DatasetRelations(previous);
		for (var ref : old.sources().values()) {
			String id = ref.source();
			var now = sources.get(id);
			if (now == null || ref.revision() == now.revision()) {
				continue;
			}
			List<String> kept = new ArrayList<>();
			List<String> adjusted = new ArrayList<>();
			List<String> removed = new ArrayList<>();
			for (var field : previous.fields()) {
				if (!id.equals(old.origin(field))) {
					continue;
				}
				var next = spec.fields().stream().filter(f -> id.equals(origin(f)) && f.label().equals(field.label())).findFirst();
				if (next.isEmpty()) {
					removed.add(field.label());
				} else if (sameBinding(field, next.get())) {
					kept.add(field.label());
				} else {
					adjusted.add(field.label());
				}
			}
			result.add(new Revision(id, ref.revision(), now.revision(), kept, adjusted, removed));
		}
		return result;
	}

	private static boolean sameBinding(Field old, Field next) {
		return old.column().equals(next.column()) && old.role().equals(next.role()) && (!old.numeric() || old.op().equals(next.op()));
	}

	Map<String, Set<String>> requiredColumns() {
		Map<String, Set<String>> needed = new LinkedHashMap<>();
		sources.forEach((id, relation) -> {
			var names = new HashSet<String>();
			if (relation.tenant() != null && !relation.tenant().isBlank()) {
				names.add(relation.tenant());
			}
			needed.put(id, names);
		});
		for (var link : links) {
			for (var pair : link.pairs()) {
				needed.get(link.parent()).add(pair.left());
				needed.get(link.table().source()).add(pair.right());
			}
		}
		for (var field : spec.fields()) {
			needed.get(origin(field)).add(field.column());
		}
		return needed;
	}

	List<Link> links() {
		return List.copyOf(links);
	}

	String origin(Field field) {
		if (spec.links() != null) {
			check(sources.containsKey(field.source()), "字段来源已变化，请重新选择");
			return field.source();
		}
		check(field.source() == null && (!field.right() || spec.lookup() != null), "字段来源无效");
		return field.right() ? spec.lookup().source() : spec.main().source();
	}

	private static void businessColumn(Relation ref, String column) {
		check(column != null && !column.isBlank() && !DatasetModel.tenantName(column) && !column.equals(ref.tenant()), "请选择非租户列作为关联键");
	}

	private static List<String> key(List<String> row, List<Integer> positions) {
		var values = new ArrayList<String>(positions.size());
		for (int pos : positions) {
			String part = DatasetModel.clean(row.get(pos));
			if (part == null) {
				return null;
			}
			values.add(part);
		}
		return values;
	}

	List<Branch> prepare(long tenant, Map<String, Table> tables) {
		sources.forEach((id, ref) -> DatasetModel.scope(tenant, tables.get(id), ref));
		var branches = new ArrayList<Branch>();
		for (var link : links) {
			Table parent = tables.get(link.parent());
			Table child = tables.get(link.table().source());
			var left = link.pairs().stream().map(p -> DatasetModel.index(parent, p.left())).toList();
			var right = link.pairs().stream().map(p -> DatasetModel.index(child, p.right())).toList();
			Map<List<String>, List<String>> values = new HashMap<>();
			String name = "关联表 " + (branches.size() + 1);
			for (var row : child.rows()) {
				var keys = key(row, right);
				check(keys != null && values.putIfAbsent(keys, row) == null, name + " 的键为空或重复，请补充组合键或清理档案");
			}
			branches.add(new Branch(link, left, values, name));
		}
		return branches;
	}

	record Revision(String source, int before, int after, List<String> kept, List<String> adjusted, List<String> removed) {
	}

	record Pair(String left, String right) {
	}

	record Link(String parent, Relation table, List<Pair> pairs, boolean strict) {
	}

	record Match(String source, int matched, int missing, int upstream) {
	}

	static final class Branch {
		private final Link link;
		private final List<Integer> positions;
		private final Map<List<String>, List<String>> index;
		private final String name;
		private int matched;
		private int missing;
		private int upstream;

		Branch(Link link, List<Integer> positions, Map<List<String>, List<String>> index, String name) {
			this.link = link;
			this.positions = positions;
			this.index = index;
			this.name = name;
		}

		boolean attach(Map<String, List<String>> row, int number) {
			var parent = row.get(link.parent());
			if (parent == null) {
				upstream++;
				return false;
			}
			var found = index.get(key(parent, positions));
			if (found == null) {
				check(!link.strict(), name + " 未匹配到主表第 " + number + " 行，请检查键值或选择保留未匹配行");
				missing++;
				return false;
			}
			row.put(link.table().source(), found);
			matched++;
			return true;
		}

		Match result() {
			return new Match(link.table().source(), matched, missing, upstream);
		}
	}
}
