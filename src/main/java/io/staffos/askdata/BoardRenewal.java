
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import static io.staffos.askdata.Store.permit;

import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.DatasetBoards.Sheet;
import io.staffos.askdata.DatasetBoards.Tile;
import io.staffos.askdata.DatasetIndicators.Catalog;
import io.staffos.askdata.DatasetQuestion.Hit;
import io.staffos.askdata.DatasetQuestion.Parsed;
import io.staffos.askdata.Datasets.Frame;
import io.staffos.askdata.Datasets.Head;
import io.staffos.askdata.Definitions.Condition;
import io.staffos.askdata.DialogueParser.Intent;
import io.staffos.askdata.IndicatorMath.Plan;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 只从原作品恢复结构。历史快照仅供连续持有数据集的作者对账。 */
final class BoardRenewal {
	private final Frame current;
	private final Sheet sheet;
	private final Input input;
	private final Map<String, Set<String>> uses = new LinkedHashMap<>();
	private final Map<String, Set<String>> selected = new LinkedHashMap<>();
	private final Map<String, Plan> metrics = new LinkedHashMap<>();
	private final Map<String, Set<String>> options = new LinkedHashMap<>();
	private final List<Column> columns = new ArrayList<>();
	final Frame prior;

	static boolean author(Actor a, Frame f) {
		return f.head().owner().equals(Long.toString(a.uid())) && SourceController.fullScope(a) && !f.scope().limited() && a.has("board:edit")
			&& a.has("board:render") && a.has("source:publish");
	}

	static boolean changed(Sheet s, Frame f) {
		return s.version() < f.head().version() || s.version() == f.head().version() && !s.book().equals(f.book().id());
	}

	private static Head previous(Store store, Actor a, Head head, Sheet sheet) {
		String key = head.id() + ":" + sheet.version();
		Head old = store.need(a.tenant(), "datasetVersion", key, Head.class);
		permit(head.owner().equals(old.owner()) && head.id().equals(old.id()));
		conflict(old.active() && old.version() == sheet.version() && sheet.digest().equals(old.digest()), "基版快照已不可用");
		conflict(sheet.version() > Datasets.barrier(store, a, head), "数据集曾撤回或负责人变化，请重新制作看板");
		return old;
	}

	BoardRenewal(Store store, Actor a, BoardProjection target, Sheet sheet, Input input) {
		this.sheet = sheet;
		this.input = input;
		current = target.frame;
		var head = previous(store, a, current.head(), sheet);
		var fields = head.spec().outputs();
		var terms = new LinkedHashSet<Vocabulary.Term>();
		for (var tile : sheet.tiles()) {
			var q = tile.intent().query();
			q.hits().forEach(hit -> terms.add(hit.term()));
			if (!DatasetQuestion.COUNT.equals(q.measure())) {
				if (fields.stream().anyMatch(f -> f.numeric() && f.label().equals(q.measure()))) {
					use(q.measure(), "度量");
				} else {
					metrics.computeIfAbsent(q.measure(), key -> BoardBindings.historical(store, a, head, sheet, key));
				}
			}
			use(q.group(), "分组");
			if (q.column() != null) {
				use(q.column(), "列分组");
			}
			use(tile.drill(), "下钻");
			if (tile.levels() != null) {
				tile.levels().forEach(name -> use(name, "下钻"));
			}
			for (var condition : q.conditions()) {
				use(condition.field(), "固定条件");
				condition.values().forEach(v -> select(condition.field(), v));
			}
			for (var filter : tile.intent().filters()) {
				use(filter.field(), "筛选");
				if (filter.through() == null) {
					filter.values().forEach(value -> select(filter.field(), value));
				}
			}
		}
		for (var field : fields) {
			var name = field.label();
			if (uses.containsKey(name)) {
				columns.add(new Column(name, field.role(), uses.get(name), selected.getOrDefault(name, Set.of())));
			}
		}
		conflict(columns.size() == uses.size(), "原看板依赖的字段已无法核对");
		target.options().forEach(options::put);
		var book = new Vocabulary.Book(sheet.book(), 0, List.copyOf(terms));
		prior = new Frame(head, DatasetScope.require(store, a, head), book, new Catalog(sheet.registry(), List.copyOf(metrics.values())));
	}

	private void use(String name, String purpose) {
		if (!name.isEmpty()) {
			uses.computeIfAbsent(name, k -> new LinkedHashSet<>()).add(purpose);
		}
	}

	private void select(String name, String value) {
		selected.computeIfAbsent(name, k -> new LinkedHashSet<>()).add(value);
	}

	Source inspect(BoardProjection.Output old) {
		return new Source(columns, options, old.widgets());
	}

	private String mapped(String name) {
		return name.isEmpty() ? "" : input.mapping().get(name);
	}

	private String value(String field, String old) {
		if (options.getOrDefault(mapped(field), Set.of()).contains(old)) {
			return old;
		}
		var replacements = input.values().get(field);
		return replacements == null ? null : replacements.get(old);
	}

	private void validate() {
		check(input.mapping() != null && uses.keySet().equals(input.mapping().keySet()) && input.values() != null
			&& selected.keySet().containsAll(input.values().keySet()), "请逐一核对看板使用的字段和条件值");
		var targets = new HashSet<String>();
		for (var col : columns) {
			String name = col.label();
			String match = mapped(name);
			check(current.head().spec().outputs().stream().anyMatch(f -> f.label().equals(match) && f.role().equals(col.role())), "请为「" + name + "」选择同角色字段");
			check(targets.add(match), "不同的原字段不能映射到同一字段");
			var allowed = options.getOrDefault(match, Set.of());
			var replacements = input.values().getOrDefault(name, Map.of());
			check(replacements != null && col.values().containsAll(replacements.keySet()) && replacements.keySet().stream().noneMatch(allowed::contains),
				"仅允许替换已消失的条件值");
			var assigned = new HashSet<String>();
			for (String old : col.values()) {
				String next = value(name, old);
				check(next != null && allowed.contains(next), "请为「" + name + "」中的「" + old + "」选择新版有效值");
				check(assigned.add(next), "不同的条件值不能合并为同一值");
			}
		}
	}

	private Condition condition(Condition old) {
		return old == null ? null
			: new Condition(mapped(old.field()), value(old.field(), old.value()),
				old.also() == null ? null : old.also().stream().map(v -> value(old.field(), v)).toList());
	}

	private Hit hit(Hit old) {
		var term = old.term();
		var expected = term.conditions().stream().map(this::condition).toList();
		var candidates = current.book().terms().stream()
			.filter(t -> t.words().contains(old.word()) && t.field().equals(mapped(term.field())) && t.conditions().equals(expected)).toList();
		check(candidates.size() == 1, "请先在业务词典发布匹配字段和固定条件的「" + old.word() + "」");
		return new Hit(old.word(), candidates.get(0));
	}

	private DialogueFilter translateFilter(DialogueFilter filter) {
		var name = filter.field();
		if (filter.through() != null) {
			return new DialogueFilter(mapped(name), filter.value(), null, false, filter.through());
		}
		var items = filter.values().map(v -> value(name, v)).toList();
		return new DialogueFilter(mapped(name), items.get(0), items.size() > 1 ? items.subList(1, items.size()) : null, filter.exclude());
	}

	private Parsed query(Parsed q) {
		var metric = metrics.get(q.measure());
		String measure = q.measure();
		String alias = q.indicatorAlias();
		if (metric != null) {
			String code = metric.rule().code();
			var next = current.registry().find(code);
			check(next != null, "请先发布同编码指标「" + code + "」");
			measure = next.rule().name();
			if (alias != null && !next.rule().aliases().contains(alias)) {
				alias = null;
			}
		} else if (!DatasetQuestion.COUNT.equals(measure)) {
			measure = mapped(measure);
		}
		return new Parsed(measure, mapped(q.group()), q.op(), q.hits().stream().map(this::hit).toList(), condition(q.condition()), alias,
			q.column() == null ? null : mapped(q.column()));
	}

	List<Tile> translate(BoardProjection target) {
		validate();
		var result = new ArrayList<Tile>();
		for (var tile : sheet.tiles()) {
			var intent = new Intent(query(tile.intent().query()), tile.intent().filters().stream().map(this::translateFilter).toList());
			var next = new Tile(tile.title(), tile.chart(), tile.width(), mapped(tile.drill()), intent, tile.display(),
				tile.levels() == null ? null : tile.levels().stream().map(this::mapped).toList());
			BoardDrill.validate(next);
			check(target.visible(next), "组件「" + tile.title() + "」的分组、下钻、日期区间或筛选已不可用，请核对映射和授权");
			result.add(next);
		}
		return result;
	}

	Report preview(Store store, Actor a, BoardProjection.Output old, BoardProjection.Output updated) {
		var identity = List.of(a.tenant(), a.uid(), a.version(), current.head().version(), current.head().digest(), current.scope().stamp, current.book().id(),
			current.registry().id());
		var stamp = Store.hash(store.json.writeValueAsString(List.of(identity, sheet, Boolean.TRUE.equals(input.shared()), old.widgets(), updated.widgets())));
		return new Report(updated.widgets(), stamp);
	}

	record Input(Datasets.Selection dataset, String id, Boolean shared, Map<String, String> mapping, Map<String, Map<String, String>> values, String stamp) {
	}

	record Column(String label, String role, Set<String> uses, Set<String> values) {
	}

	record Source(List<Column> columns, Map<String, Set<String>> options, List<BoardProjection.Result> before) {
	}

	record Report(List<BoardProjection.Result> after, String stamp) {
	}
}
