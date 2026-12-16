
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.permit;
import io.staffos.askdata.DatasetBoards.Tile;
import io.staffos.askdata.DatasetQuestion.Parsed;
import io.staffos.askdata.Datasets.Frame;
import io.staffos.askdata.Definitions.Condition;
import io.staffos.askdata.DialogueParser.Intent;
import io.staffos.askdata.IndicatorMath.Plan;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** 每次打开、预览或下钻均用当前读者的一个授权快照重算全部组件。 */
final class BoardProjection {
	final Frame frame;
	private final DatasetDialogue dialogue;
	private final DatasetModel.Snapshot snapshot;
	private final DialogueParser parser;
	private final Map<String, TreeSet<String>> values;
	private final List<String> dimensions;
	private final List<String> measures;

	BoardProjection(Frame f, DatasetModel.Snapshot snapshot, DatasetDialogue dialogue) {
		values = new LinkedHashMap<>();
		this.frame = f;
		this.snapshot = snapshot;
		this.dialogue = dialogue;
		parser = new DialogueParser(f, snapshot);
		var fields = f.scope().view.spec().outputs();
		dimensions = fields.stream().filter(x -> !x.numeric()).map(DatasetModel.Field::label).toList();
		measures = fields.stream().filter(DatasetModel.Field::numeric).map(DatasetModel.Field::label).toList();
		for (int i = 0; i < dimensions.size(); i++) {
			String name = dimensions.get(i);
			if (f.scope().plain(name)) {
				var options = new TreeSet<String>();
				for (var row : snapshot.groups()) {
					var label = row.dimensions().get(i);
					if (label != null && !label.isBlank()) {
						options.add(label);
					}
				}
				values.put(name, options);
			}
		}
	}

	// 只替换计算计划。一次目录请求的授权快照与筛选候选保持一致。
	private BoardProjection(BoardProjection source, Frame pinned) {
		frame = pinned;
		snapshot = source.snapshot;
		dialogue = source.dialogue;
		parser = new DialogueParser(frame, snapshot);
		values = source.values;
		dimensions = source.dimensions;
		measures = source.measures;
	}

	BoardProjection withCatalog(DatasetIndicators.Catalog catalog) {
		var pinned = new Frame(frame.head(), frame.scope(), frame.book(), catalog);
		return new BoardProjection(this, pinned);
	}

	Map<String, TreeSet<String>> options() {
		return values;
	}

	private Plan plan(Parsed q) {
		return frame.registry().items().stream().filter(p -> p.rule().name().equals(q.measure())).findFirst().orElse(null);
	}

	private boolean allowed(Condition c) {
		return c == null || values.containsKey(c.field()) && values.get(c.field()).containsAll(c.values());
	}

	// 不把高权限作者的指标定义或筛选值复制给低权限读者。
	boolean visible(Tile w) {
		var q = w.intent().query();
		var p = plan(q);
		if (p == null && !measures.contains(q.measure()) && !DatasetQuestion.COUNT.equals(q.measure())) {
			return false;
		}
		if (!q.group().isEmpty() && (!dimensions.contains(q.group()) || p != null && !p.rule().axes().contains(q.group()))) {
			return false;
		}
		if (q.column() != null && (!dimensions.contains(q.column()) || p != null && !p.rule().axes().contains(q.column()))) {
			return false;
		}
		if (!w.drill().isEmpty() && BoardDrill.path(w).stream().anyMatch(name -> !values.containsKey(name) || p != null && !p.rule().axes().contains(name))) {
			return false;
		}
		return q.conditions().stream().allMatch(this::allowed) && q.hits().stream().allMatch(h -> frame.book().terms().contains(h.term()))
			&& w.intent().filters().stream().allMatch(f -> values.containsKey(f.field())
				&& (f.through() == null ? f.values().allMatch(values.get(f.field())::contains) : values.get(f.field()).stream().anyMatch(f::accepts)));
	}

	private Map<String, TreeSet<String>> controls(List<Tile> tiles) {
		var common = new LinkedHashMap<>(values);
		for (var tile : tiles) {
			var p = plan(tile.intent().query());
			if (p != null) {
				common.keySet().retainAll(p.rule().axes());
			}
		}
		return common;
	}

	private Intent combine(Tile tile, Map<String, DialogueFilter> selected) {
		var query = tile.intent().query();
		var by = new LinkedHashMap<String, DialogueFilter>();
		tile.intent().filters().forEach(c -> by.put(c.field(), c));
		selected.forEach((key, value) -> {
			var old = by.get(key);
			if (value.through() != null) {
				var fixed = tile.intent().query().conditions().stream().filter(c -> key.equals(c.field())).findFirst().orElse(null);
				by.put(key, BoardPeriod.intersect(tile.title(), value, old, fixed));
			} else {
				check(old == null || value.values().allMatch(old::accepts), "与组件「" + tile.title() + "」的预设条件冲突，请更改或清除筛选");
				by.put(key, value);
			}
		});
		check(by.size() <= 4, "当前组件已达四个筛选条件，请先清除部分条件");
		var level = BoardDrill.current(tile, selected);
		if (!level.equals(query.group())) {
			query = new Parsed(query.measure(), level, query.op(),
				query.hits().stream()
					.filter(h -> h.term().field().equals(tile.intent().query().measure()) || h.term().field().equals(tile.intent().query().column())).toList(),
				query.condition(), query.indicatorAlias(), query.column());
		}
		return new Intent(query, List.copyOf(by.values()));
	}

	// 指标卡的拆解只用于解释总计，继续问数始终沿用原计划。
	private Breakdown detail(Tile tile, Intent intent, Datasets.Answer answer, Map<String, TreeSet<String>> common) {
		if (!"card".equals(tile.chart()) || answer.rows() == 0) {
			return null;
		}
		if (!answer.group().isEmpty()) {
			return new Breakdown(answer.group(), answer.groups());
		}
		var axis = common.keySet().stream().filter(d -> intent.filters().stream().noneMatch(c -> d.equals(c.field()))).findFirst();
		if (axis.isEmpty()) {
			return null;
		}
		var q = intent.query();
		var by = new Parsed(q.measure(), axis.get(), q.op(), q.hits(), q.condition());
		var result = dialogue.evaluate(frame, parser, new Intent(by, intent.filters()));
		return new Breakdown(axis.get(), result.groups());
	}

	Output render(List<Tile> tiles, Map<String, String> first, BoardCascade.Input cascade) {
		permit(tiles.stream().allMatch(this::visible));
		var common = controls(tiles);
		var selected = BoardCascade.selections(first, cascade, common, parser);
		var linked = cascade == null ? null : new BoardCascade(dimensions, cascade, selected, common, parser);
		if (linked != null) {
			for (var tile : tiles) {
				linked.include(tile, snapshot.groups(), plan(tile.intent().query()));
			}
			linked.validate();
		}
		var widgets = new ArrayList<Result>();
		for (var tile : tiles) {
			var intent = combine(tile, selected);
			var answer = dialogue.evaluate(frame, parser, intent);
			widgets.add(new Result(tile.title(), tile.chart(), tile.width(), tile.drill(), tile.intent().query().group(), intent, answer,
				detail(tile, intent, answer, common), tile.display(), tile.levels()));
		}
		return new Output(linked == null ? common : linked.controls, widgets, null, List.of(), linked == null ? Map.of() : linked.guides);
	}

	record Breakdown(String group, List<Datasets.Row> groups) {
	}

	record Result(String title, String chart, int width, String drill, String origin, Intent intent, Datasets.Answer answer, Breakdown detail,
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) DatasetBoards.Display display,
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY) List<String> levels) {
	}

	record Output(Map<String, TreeSet<String>> controls, List<Result> widgets, String state, List<BoardBindings.Change> changes,
		Map<String, BoardCascade.Guide> guides) {
	}
}
