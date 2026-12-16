
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;

import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.Datasets.Frame;
import io.staffos.askdata.DialogueParser.Intent;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/** 收藏可跨快照复用。先在当前授权下核对所有依赖，再决定能否展示计划。 */
final class QuestionStars {
	private static final String KIND = "questionStar";
	private static final String INVALID = "收藏已移除或条件不再可用，请刷新收藏";
	private final Store store;
	private final Datasets datasets;
	private final DatasetDialogue dialogue;
	private final Actor actor;
	private final Frame frame;
	private final String prefix;
	private final String stamp;
	private final Map<String, Set<String>> values = new HashMap<>();
	private final Map<String, List<String>> dependencies;
	private final Map<String, Object> fields = new HashMap<>();

	QuestionStars(Store store, Datasets datasets, DatasetDialogue dialogue, Actor actor, Frame frame, String stamp) {
		this.store = store;
		this.datasets = datasets;
		this.dialogue = dialogue;
		this.actor = actor;
		this.frame = frame;
		this.stamp = stamp;
		prefix = frame.head().id() + ":" + actor.uid() + ":";
		var spec = frame.head().spec();
		spec.fields().forEach(item -> fields.put(item.label(), item));
		if (spec.calculations() != null) {
			spec.calculations().forEach(item -> fields.put(item.label(), item));
		}
		dependencies = new CalculatedRows(spec, new DatasetRelations(spec)).dependencies();
	}

	private List<Star> list() {
		return store.db.query("SELECT content FROM asset WHERE tenant=? AND kind=? AND owner_id=? AND id LIKE ? ORDER BY modified DESC,id",
			(rs, i) -> store.json.readValue(rs.getString(1), Star.class), actor.tenant(), KIND, actor.uid(), prefix + "%");
	}

	Object handle(Sales.Question q, HttpServletRequest req) {
		check(Objects.toString(q.text(), "").isBlank() && Objects.toString(q.dataset().filter(), "").isEmpty()
			&& Objects.toString(q.dataset().value(), "").isEmpty(), "收藏仅使用已保存的查询步骤");
		var id = q.parent();
		if ("stars".equals(q.mode())) {
			check(id == null, "请勿指定步骤");
			var items = list();
			if (!items.isEmpty()) {
				index(datasets.snapshot(actor, frame));
			}
			var result = items.stream().map(this::describe).toList();
			datasets.confirm(actor, frame, req);
			return Map.of("items", result);
		}
		check(id != null && id.matches("[a-f0-9-]{36}"), "请选择有效的步骤或收藏");
		return datasets.tx.execute(status -> {
			conflict(!store.db.queryForList("SELECT id FROM asset WHERE tenant=? AND kind=? AND id=? FOR UPDATE", String.class, actor.tenant(), Datasets.HEAD,
				frame.head().id()).isEmpty(), INVALID);
			Object result;
			if ("star".equals(q.mode())) {
				dialogue.lockStep(actor, frame, id);
				result = save(dialogue.previous(actor, frame, id).intent());
			} else {
				var star = store.get(actor.tenant(), KIND, prefix + id, Star.class);
				conflict(star != null, INVALID);
				if ("unstar".equals(q.mode())) {
					store.remove(actor.tenant(), KIND, prefix + id);
					result = Map.of("removed", id);
				} else {
					result = run(star, q.previewStamp());
				}
			}
			datasets.confirm(actor, frame, req);
			return result;
		});
	}

	private Object save(Intent intent) {
		var items = list();
		String binding = binding(intent);
		var old = items.stream().filter(s -> s.intent().equals(intent) && s.binding().equals(binding)).findFirst();
		check(old.isPresent() || items.size() < 30, "已收藏 30 条，请先移除不再使用的问题");
		var id = old.map(Star::id).orElseGet(Store::id);
		var next = new Star(id, Instant.now(), frame.head().version(), stamp, binding, intent);
		store.put(actor.tenant(), KIND, prefix + id, actor.uid(), next);
		return Map.of("id", id, "existing", old.isPresent());
	}

	// 只索引授权投影。排除条件中的每个值也要重新确认，避免展示已不可见的旧值。
	private void index(DatasetModel.Snapshot snapshot) {
		int index = 0;
		for (var field : frame.scope().view.spec().outputs()) {
			if (!field.numeric()) {
				var set = new HashSet<String>();
				for (var group : snapshot.groups()) {
					set.add(group.dimensions().get(index));
				}
				values.put(field.label(), set);
				index++;
			}
		}
	}

	private boolean visible(Intent intent) {
		var parsed = intent.query();
		if (!parsed.hits().stream().allMatch(hit -> frame.book().terms().contains(hit.term()))) {
			return false;
		}
		for (var filter : intent.filters()) {
			var allowed = values.get(filter.field());
			if (allowed == null || !frame.scope().plain(filter.field()) || filter.through() == null && !filter.values().allMatch(allowed::contains)) {
				return false;
			}
		}
		return parsed.conditions().stream().allMatch(c -> frame.scope().plain(c.field()) && values.getOrDefault(c.field(), Set.of()).containsAll(c.values()));
	}

	private void conditions(MetricFilter scope, Set<String> names) {
		if (scope != null) {
			scope.values().forEach(c -> names.add(c.field()));
			scope.groups().forEach(g -> conditions(g, names));
		}
	}

	private void plan(IndicatorMath.Plan metric, List<Object> parts, Set<String> names) {
		if (metric != null) {
			parts.add(metric.rule());
			conditions(metric.rule().scope(), names);
			if (metric.left() == null) {
				names.add(metric.rule().left());
				if (metric.rule().atTime()) {
					names.add(metric.rule().timeField());
				}
			}
			plan(metric.left(), parts, names);
			plan(metric.right(), parts, names);
		}
	}

	private void include(Set<String> names, String name) {
		if (names.add(name)) {
			dependencies.getOrDefault(name, List.of()).forEach(key -> include(names, key));
		}
	}

	// 采用实际使用的字段和公式，不绑定整份目录的版本号。无关新增列不会使收藏失效。
	private String binding(Intent intent) {
		var query = intent.query();
		var names = new TreeSet<String>();
		var parts = new ArrayList<Object>();
		var metric = frame.registry().items().stream().filter(p -> p.rule().name().equals(query.measure())).findFirst();
		if (metric.isPresent()) {
			plan(metric.get(), parts, names);
		} else if (!"记录数".equals(query.measure())) {
			names.add(query.measure());
		}
		if (!query.group().isEmpty()) {
			names.add(query.group());
			if (query.column() != null) {
				names.add(query.column());
			}
		}
		intent.filters().forEach(f -> names.add(f.field()));
		query.conditions().forEach(c -> names.add(c.field()));
		var all = new TreeSet<String>();
		names.forEach(n -> include(all, n));
		for (var field : all) {
			parts.add(fields.get(field));
			parts.add(frame.scope().masked.contains(field));
			parts.add(frame.scope().hidden.contains(field));
		}
		return Store.hash(store.json.writeValueAsString(parts));
	}

	private Item describe(Star s) {
		boolean safe = visible(s.intent()) && s.binding().equals(binding(s.intent()));
		var proof = safe ? Store.hash(store.json.writeValueAsString(List.of(s, stamp))) : null;
		return new Item(s.id(), s.time(), s.version(), !stamp.equals(s.stamp()), safe ? s.intent() : null, proof);
	}

	private Object run(Star star, String proof) {
		var snapshot = datasets.snapshot(actor, frame);
		index(snapshot);
		var item = describe(star);
		conflict(item.intent() != null && item.proof().equals(proof), INVALID);
		var answer = dialogue.evaluate(frame, new DialogueParser(frame, snapshot), item.intent());
		if (item.review()) {
			store.put(actor.tenant(), KIND, prefix + star.id(), actor.uid(),
				new Star(star.id(), star.time(), frame.head().version(), stamp, star.binding(), item.intent()));
		}
		return Map.of("answer", answer, "turn", dialogue.remember(actor, frame, null, item.intent()));
	}

	record Star(String id, Instant time, int version, String stamp, String binding, Intent intent) {
	}

	record Item(String id, Instant time, int version, boolean review, Intent intent, String proof) {
	}
}
