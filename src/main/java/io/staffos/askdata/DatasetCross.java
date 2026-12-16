
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import io.staffos.askdata.DatasetModel.Group;
import io.staffos.askdata.Datasets.Row;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;

/** 列汇总和交叉项都从原分组重算，避免把平均值、去重数和比率相加。 */
final class DatasetCross {
	private DatasetCross() {
	}

	static Table build(List<String> names, String row, String column, List<Group> groups, Aggregate aggregate) {
		if (column == null) {
			return null;
		}
		int y = names.indexOf(row);
		int x = names.indexOf(column);
		check(x >= 0 && y >= 0 && x != y, "交叉表需要两个不同的可用分组维度");
		var order = Comparator.nullsLast(String::compareTo);
		var buckets = new TreeMap<String, List<Group>>(order);
		for (var item : groups) {
			buckets.computeIfAbsent(item.dimensions().get(x), k -> new ArrayList<>()).add(item);
		}
		var axes = List.of(row, column);
		var result = new ArrayList<Column>();
		buckets.forEach((label, items) -> {
			var parts = new TreeMap<String, List<Group>>(order);
			for (var item : items) {
				parts.computeIfAbsent(item.dimensions().get(y), k -> new ArrayList<>()).add(item);
			}
			var total = aggregate.compute(label, items, List.of(column));
			var cells = new ArrayList<Row>();
			parts.forEach((key, slice) -> cells.add(aggregate.compute(key, slice, axes)));
			result.add(new Column(label, total.value(), total.rows(), cells));
		});
		return new Table(column, result);
	}

	record Table(String field, List<Column> columns) {
	}

	record Column(String label, String value, int rows, List<Row> cells) {
	}

	interface Aggregate {
		Row compute(String label, List<Group> groups, List<String> axes);
	}
}
