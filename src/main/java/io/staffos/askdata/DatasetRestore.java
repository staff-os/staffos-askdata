
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import static io.staffos.askdata.Store.permit;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.DatasetModel.Field;
import io.staffos.askdata.DatasetModel.Snapshot;
import io.staffos.askdata.DatasetModel.Spec;
import io.staffos.askdata.Datasets.Head;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;

/** 只从本租户的已发布版本恢复，不接受客户端回传的字段、授权或快照。 */
final class DatasetRestore {
	static final String SCHEMA = "datasetSchemaVersion";
	static final String LOG = "datasetRestore";
	private static final int SIZE = 10;
	private final Datasets datasets;
	private final Store store;
	private final Actor actor;
	private final Request input;
	private final Head current;

	DatasetRestore(Datasets datasets, Actor actor, Request input) {
		this.datasets = datasets;
		store = datasets.store;
		this.actor = actor;
		this.input = input;
		Datasets.manage(actor);
		actor.require("source:preview");
		actor.require("query:run");
		check(input.id() != null, "请选择数据集");
		current = store.need(actor.tenant(), Datasets.HEAD, input.id(), Head.class);
		verify(false);
	}

	private void verify(boolean lock) {
		if (lock) {
			store.db.queryForList("SELECT id FROM asset WHERE tenant=? AND kind=? AND id=? FOR UPDATE", String.class, actor.tenant(), Datasets.HEAD,
				current.id());
		}
		var h = store.need(actor.tenant(), Datasets.HEAD, current.id(), Head.class);
		permit(h.owner().equals(Long.toString(actor.uid())));
		conflict(h.active() && Objects.equals(h.version(), input.version()) && current.equals(h), "数据集已变更或撤回，请刷新");
		permit(!DatasetScope.require(store, actor, h).limited());
	}

	Object inspect(String action, HttpServletRequest req) {
		check("list".equals(action) || "preview".equals(action), "请选择版本列表或核对操作");
		Object result = "list".equals(action) ? page() : prepare(false).review();
		datasets.access.confirm(req, actor);
		verify(false);
		return result;
	}

	private Page page() {
		int page = Objects.requireNonNullElse(input.page(), 1);
		int boundary = Datasets.barrier(store, actor, current);
		check(page > 0 && (page - 1L) * SIZE < current.version() - boundary, "版本页码超出范围");
		var history = store.db.query(
			"SELECT v.content,r.content FROM asset v LEFT JOIN asset r ON r.tenant=v.tenant AND r.id=v.id AND r.owner_id=v.owner_id AND r.kind=? "
				+ "WHERE v.tenant=? AND v.owner_id=? AND v.kind='datasetVersion' AND v.id LIKE ? ORDER BY LENGTH(v.id) DESC,v.id DESC LIMIT ? OFFSET ?",
			(row, i) -> {
				Head h = store.json.readValue(row.getString(1), Head.class);
				String log = row.getString(2);
				return entry(h, log == null ? null : store.json.readValue(log, Note.class));
			}, LOG, actor.tenant(), actor.uid(), current.id() + ":%", SIZE + 1, (page - 1) * SIZE);
		var open = history.stream().takeWhile(e -> e.version() > boundary).toList();
		return new Page(open.stream().limit(SIZE).toList(), open.size() > SIZE, boundary);
	}

	private Entry entry(Head h, Note note) {
		permit(h.owner().equals(current.owner()) && h.id().equals(current.id()));
		var receipt = h.receipt();
		String operation = "全量发布";
		if (note != null) {
			operation = "历史恢复";
		} else if (receipt != null) {
			operation = receipt.correction() == null ? "批次追加" : "批次更正";
			if (receipt.action() != null) {
				operation = receipt.action().removal() ? "移除批次" : "恢复批次";
			}
		}
		return new Entry(h.version(), h.time(), h.summary().rows(), h.summary().groups(), operation, note);
	}

	private Prepared prepare(boolean lock) {
		int target = Objects.requireNonNullElse(input.target(), 0);
		check(target > 0 && target < current.version(), "请选择早于当前版的历史版本");
		String key = current.id() + ":" + target;
		var old = store.need(actor.tenant(), "datasetVersion", key, Head.class);
		permit(old.owner().equals(current.owner()) && old.id().equals(current.id()));
		var s = old.spec();
		var now = current.spec();
		var spec = new Spec(current.id(), current.version(), now.name(), s.main(), s.lookup(), s.strict(), s.fields(), List.of(), s.links(), s.calculations(),
			now.quality());
		var relations = DatasetModel.validate(spec);
		conflict(s.main().equals(now.main()) && relations.links().equals(new DatasetRelations(now).links()), "来源、修订或关联已更换，请使用更新版本重新核对");
		var origins = new TreeMap<String, DatasetLineage.Identity>();
		new TreeMap<>(relations.sources()).forEach((id, ref) -> origins.put(id, DatasetLineage.Identity.of(datasets.source(actor.tenant(), ref, lock))));
		verify(lock);
		conflict(old.active() && old.version() == target && target > Datasets.barrier(store, actor, current), "不能跨越撤回、缺失快照或负责人变更恢复");
		var data = store.need(actor.tenant(), "datasetValues", key, Snapshot.class);
		conflict(data.summary().equals(old.summary()) && data.groups().size() == old.summary().groups(), "历史快照不完整，请重新发布");
		var schema = store.get(actor.tenant(), SCHEMA, key, DatasetSchema.class);
		var state = DatasetScope.state(store, actor.tenant(), current);
		var report = DatasetQuality.evaluate(spec, data);
		String stamp = Store.hash(store.json.writeValueAsString(
			List.of(actor.tenant(), actor.uid(), actor.version(), current, old, data, state.revision(), origins, java.util.Optional.ofNullable(schema))));
		var review = new Review(side(current), side(old), report, schema == null, now.readers().size(), state.rules().size(), stamp);
		return new Prepared(spec, data, review, schema, new DatasetLineage.Origins(origins));
	}

	private static Side side(Head h) {
		var fields = new ArrayList<Column>();
		int number = 0;
		int base = (int) h.spec().fields().stream().filter(Field::numeric).count();
		var spec = h.spec();
		var relations = new DatasetRelations(spec);
		for (var f : spec.outputs()) {
			String sum = null;
			String control = null;
			if (f.numeric()) {
				var stat = h.summary().totals().get(number);
				if (stat.count() > 0) {
					sum = stat.sum().toPlainString();
					if (number == 0) {
						control = "total";
					} else if (number == base) {
						control = "calculatedTotal";
					}
				}
				number++;
			}
			var definition = f.column();
			if (spec.fields().contains(f)) {
				definition = (relations.origin(f).equals(spec.main().source()) ? "主表" : "关联表") + " · " + f.column();
			} else {
				definition = spec.calculations().stream().filter(c -> c.label().equals(f.label())).findFirst().orElseThrow().formula();
			}
			fields.add(new Column(f.label(), definition, f.role(), f.op(), sum, control));
		}
		return new Side(h.version(), h.summary().rows(), h.summary().groups(), fields);
	}

	Head restore(HttpServletRequest req) {
		actor.require("source:publish");
		String reason = Objects.requireNonNullElse(input.reason(), "").strip();
		check(reason.length() >= 4 && reason.length() <= 160 && reason.chars().noneMatch(Character::isISOControl), "请填写 4 至 160 字的单行恢复原因");
		check(Boolean.TRUE.equals(input.confirm()), "请确认恢复整版并重新授权");
		datasets.access.confirm(req, actor);
		return datasets.tx.execute(status -> {
			var candidate = prepare(true);
			var review = candidate.review();
			conflict(review.digest().equals(input.digest()), "版本或授权已变化，请重新核对");
			check(review.quality() == null || review.quality().passed(), "历史数据不符合当前质量规则");
			var summary = candidate.data().summary();
			Datasets.controls(candidate.spec(), summary, input.rows(), input.total(), input.calculatedTotal());
			var head = new Head(current.id(), current.version() + 1, current.owner(), candidate.spec(), summary, review.digest(), true, Instant.now(), null);
			long t = actor.tenant();
			long user = actor.uid();
			String key = head.id() + ":" + head.version();
			datasets.save(t, user, head, candidate.data());
			if (candidate.schema() != null) {
				store.put(t, DatasetSchema.KIND, head.id(), user, new DatasetSchema(head.version(), candidate.schema().types()));
			} else {
				store.remove(t, DatasetSchema.KIND, head.id());
			}
			store.put(t, DatasetLineage.KIND, key, user, candidate.origins());
			store.put(t, LOG, key, user, new Note(input.target(), reason));
			return head;
		});
	}

	record Request(String id, Integer version, Integer page, Integer target, String digest, Integer rows, String total, String calculatedTotal, String reason,
		Boolean confirm) {
	}

	record Note(int target, String reason) {
	}

	record Entry(int version, Instant time, int rows, int groups, String operation, Note note) {
	}

	record Page(List<Entry> entries, boolean more, int boundary) {
	}

	record Column(String label, String definition, String role, String op, String sum, String control) {
	}

	record Side(int version, int rows, int groups, List<Column> fields) {
	}

	record Review(Side current, Side history, DatasetQuality.Report quality, boolean missingSchema, int readers, int rules, String digest) {
	}

	private record Prepared(Spec spec, Snapshot data, Review review, DatasetSchema schema, DatasetLineage.Origins origins) {
	}
}
