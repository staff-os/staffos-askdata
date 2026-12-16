
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import io.staffos.askdata.DatasetBoards.Tile;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** 层级由看板作者定义。当前分组只根据服务端校验后的联动条件推导。 */
final class BoardDrill {
	private BoardDrill() {
	}

	static List<String> path(Tile tile) {
		var names = new ArrayList<String>();
		names.add(tile.intent().query().group());
		if (!tile.drill().isEmpty()) {
			names.add(tile.drill());
		}
		if (tile.levels() != null) {
			names.addAll(tile.levels());
		}
		return names;
	}

	static void validate(Tile tile) {
		check(tile.levels() == null || !tile.drill().isBlank() && tile.levels().size() <= 3, "请先选择下钻维度，最多下钻四级");
		if (tile.drill().isEmpty()) {
			return;
		}
		var fields = path(tile);
		check(!"card".equals(tile.chart()) && fields.stream().allMatch(f -> f != null && !f.isBlank()), "请使用有分组的图表并补全下钻路径");
		check(new HashSet<>(fields).size() == fields.size() && !fields.contains(tile.intent().query().column()), "下钻维度不能重复或与列维度相同");
		if (tile.levels() != null) {
			// 最后一级只展示，不需要再占用一个筛选条件。
			var needed = new HashSet<>(fields.subList(0, fields.size() - 1));
			tile.intent().filters().forEach(f -> needed.add(f.field()));
			check(needed.size() <= 4, "预设筛选与下钻路径合计超过四个条件，请缩短路径或减少预设");
		}
	}

	static String current(Tile tile, Map<String, DialogueFilter> selected) {
		var fields = path(tile);
		for (var name : fields) {
			var focus = selected.get(name);
			if (focus == null || focus.also() != null || focus.through() != null) {
				return name;
			}
		}
		return fields.get(fields.size() - 1);
	}
}
