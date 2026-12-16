
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import static io.staffos.askdata.Store.permit;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.Connections.Input;
import io.staffos.askdata.Connections.Table;
import io.staffos.askdata.DatasetModel.Field;
import io.staffos.askdata.DatasetModel.Relation;
import io.staffos.askdata.DatasetModel.Snapshot;
import io.staffos.askdata.DatasetModel.Spec;
import io.staffos.askdata.DatasetModel.Stat;
import io.staffos.askdata.DatasetModel.Summary;
import io.staffos.askdata.SourceController.Source;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class Datasets {
	static final String HEAD = "datasetHead";
	final Store store;
	final Vocabulary vocabulary;
	final Connections connections;
	final Access access;
	final TransactionTemplate tx;

	Datasets(Store store, Connections connections, Access access, TransactionTemplate tx, Vocabulary vocabulary) {
		this.vocabulary = vocabulary;
		this.store = store;
		this.connections = connections;
		this.access = access;
		this.tx = tx;
	}

	static void manage(Actor a) {
		SourceController.manage(a);
		a.require("source:read");
		a.require("source:manage");
		a.require("source:inspect");
		a.require("source:validate");
	}

	// 目录与引用提示来自同一批数据。其他人的私有数据集只影响删除保护和变更校验。
	Directory directory(Actor a) {
		if (!a.has("source:manage")) {
			return new Directory(List.of(), Map.of());
		}
		var heads = store.all(a.tenant(), HEAD, Head.class);
		var mine = new ArrayList<Head>();
		var dependencies = new TreeMap<String, List<Head>>();
		boolean inspect = a.has("source:inspect") && a.has("source:validate");
		for (var h : heads) {
			if (inspect && h.owner().equals(Long.toString(a.uid()))) {
				mine.add(h);
			}
			if (h.active()) {
				for (var source : new DatasetRelations(h.spec()).sources().keySet()) {
					dependencies.computeIfAbsent(source, k -> new ArrayList<>()).add(h);
				}
			}
		}
		var usage = new TreeMap<String, Usage>();
		dependencies
			.forEach((key, refs) -> usage.put(key, new Usage(!inspect || refs.stream().anyMatch(h -> !h.owner().equals(Long.toString(a.uid()))), stamp(refs))));
		return new Directory(mine, usage);
	}

	private static String stamp(List<Head> heads) {
		return heads.isEmpty() ? "none" : Store.hash(String.join(",", heads.stream().map(h -> h.id() + ":" + h.version()).sorted().toList()));
	}

	String usageStamp(long tenant, String source) {
		return stamp(
			store.all(tenant, HEAD, Head.class).stream().filter(h -> h.active() && new DatasetRelations(h.spec()).sources().containsKey(source)).toList());
	}

	private Choice choice(Actor a, Head h, DatasetScope scope) {
		return new Choice(h.id(), h.version(), h.spec().name(),
			scope.view.spec().outputs().stream().map(f -> new Attribute(f.label(), f.role(), f.op())).toList(), h.time(),
			scope.filter(vocabulary.current(a, h)), scope.filter(DatasetIndicators.catalog(store, a, h)), scope.stamp, scope.masked.stream().sorted().toList(),
			scope.managed, h.owner().equals(Long.toString(a.uid())));
	}

	List<Choice> catalog(Actor a) {
		var out = new ArrayList<Choice>();
		for (var h : store.all(a.tenant(), HEAD, Head.class)) {
			var scope = DatasetScope.resolve(store, a, h);
			if (scope != null) {
				out.add(choice(a, h, scope));
			}
		}
		return out;
	}

	Object restrictedDefinitions(Actor a, String dataset, String type, HttpServletRequest req) {
		Head h = store.need(a.tenant(), HEAD, dataset, Head.class);
		var scope = DatasetScope.require(store, a, h);
		if (!scope.limited() && SourceController.fullScope(a)) {
			return null;
		}
		check(type.isEmpty() || "metrics".equals(type), "不支持的定义范围");
		var c = choice(a, h, scope);
		access.confirm(req, a);
		verifyScope(a, h, scope, req);
		return Map.of("edit", false, "version", h.version(), "live", type.isEmpty() ? c.vocabulary() : c.indicators());
	}

	private Head verifyScope(Actor a, Head h, DatasetScope scope, HttpServletRequest req) {
		var latest = store.need(a.tenant(), HEAD, h.id(), Head.class);
		conflict(latest.version() == h.version() && latest.active(), "数据集已更新或撤回");
		var now = DatasetScope.require(store, a, latest);
		conflict(now.stamp.equals(scope.stamp), "数据授权已变更，请刷新数据集");
		if (!scope.stamp.isEmpty()) {
			req.setAttribute("policy", scope.stamp);
		}
		return latest;
	}

	Source source(long tenant, Relation ref, boolean lock) {
		check(ref != null && ref.source() != null, "请选择已保存的连接");
		if (lock) {
			var ids = store.db.queryForList("SELECT id FROM asset WHERE tenant=? AND kind='source' AND id=? FOR UPDATE", String.class, tenant, ref.source());
			conflict(!ids.isEmpty(), "连接已删除，请刷新");
		}
		var value = store.need(tenant, "source", ref.source(), Source.class);
		conflict(!value.paused() && value.revision() == ref.revision(), "来源已暂停或版本已变化，请重新探查");
		return value;
	}

	private Table load(long tenant, Relation ref, String file) {
		Source s = source(tenant, ref, false);
		check("csv".equals(s.ref()) || file == null, "数据库来源不能同时上传文件");
		return connections.read(tenant, new Input(s.ref(), s.object(), file), true);
	}

	private Head expected(Actor actor, Spec spec, boolean lock) {
		check(spec != null, "缺少数据集定义");
		if (spec.id() == null) {
			check(spec.version() == 0, "新数据集不能指定版本");
			return null;
		}
		if (lock) {
			store.db.queryForList("SELECT id FROM asset WHERE tenant=? AND kind=? AND id=? FOR UPDATE", String.class, actor.tenant(), HEAD, spec.id());
		}
		Head h = store.need(actor.tenant(), HEAD, spec.id(), Head.class);
		permit(h.owner().equals(Long.toString(actor.uid())));
		conflict(spec.version() == h.version(), "数据集已有新版本，请刷新");
		return h;
	}

	List<DatasetAppend.Entry> imports(Actor a, DatasetAppend.History request, HttpServletRequest req) {
		manage(a);
		check(request.id() != null, "请选择数据集");
		var current = store.need(a.tenant(), HEAD, request.id(), Head.class);
		permit(current.owner().equals(Long.toString(a.uid())));
		conflict(current.version() == request.version(), "数据集已有新版本，请刷新");
		var entries = DatasetAppend.recent(store, a.tenant(), a.uid(), current);
		access.confirm(req, a);
		return entries;
	}

	private Checked compute(Actor a, Build build) {
		Spec spec = build.spec();
		var relations = DatasetModel.validate(spec);
		var previous = expected(a, spec, false);
		if (build.append() != null || build.batchAction() != null) {
			check(previous != null && Objects.equals(previous.spec().quality(), spec.quality()), "批次操作必须保留已发布的质量规则");
		}
		conflict(previous == null || previous.spec().calculations() == null || previous.spec().calculations().isEmpty() || spec.calculations() != null,
			"数据集含计算字段，请刷新页面后更新");
		check(build.replaceVersion() == null || build.append() != null, "更正需要指定原批次的防重规则");
		if (build.append() != null || build.batchAction() != null) {
			check(previous != null && previous.active() && "csv".equals(source(a.tenant(), spec.main(), false).ref()), "仅可操作在用文件主表的批次");
			permit(!DatasetScope.require(store, a, previous).limited());
			a.require("source:preview");
		}
		if (build.batchAction() != null) {
			check(build.append() == null && build.file() == null && build.lookupFile() == null && build.files() == null, "操作已发布批次时不能同时上传文件或追加");
			relations.sources().values().forEach(ref -> source(a.tenant(), ref, false));
			return new DatasetCorrection(store, a.tenant(), previous).change(build.batchAction(), spec, baseline(a, previous));
		}
		var calculations = new CalculatedRows(spec, relations);
		conflict(previous == null || previous.spec().links() == null || spec.links() != null, "请刷新页面后使用新版关系编辑器");
		Map<String, String> files = new java.util.HashMap<>();
		if (spec.links() == null) {
			check(build.files() == null, "旧版数据集不能携带额外文件");
			files.put(spec.main().source(), build.file());
			if (spec.lookup() != null) {
				files.put(spec.lookup().source(), build.lookupFile());
			}
		} else {
			check(build.file() == null && build.lookupFile() == null, "请按来源提交文件");
			if (build.files() != null) {
				check(relations.sources().keySet().containsAll(build.files().keySet()), "文件来源不在关联关系内");
				files.putAll(build.files());
			}
		}
		Map<String, Table> tables = new java.util.HashMap<>();
		relations.sources().forEach((id, ref) -> tables.put(id, load(a.tenant(), ref, files.get(id))));
		var snapshot = DatasetModel.build(a.tenant(), spec, tables, relations, calculations);
		var schema = DatasetSchema.capture(spec, relations, tables);
		var baseline = DatasetSchema.current(store, a.tenant(), previous);
		var old = previous == null ? null : previous.spec();
		var missing = schema.missing(old, baseline, spec, relations, tables);
		var incoming = new Checked(snapshot, schema, schema.changes(baseline), previous != null && baseline == null, missing, relations.revisions(old),
			DatasetTransfer.compare(old, baseline, spec, relations, schema), null, null, null);
		if (build.append() == null) {
			return incoming;
		}
		DatasetAppend.sameDefinition(previous, spec, incoming);
		var current = baseline(a, previous);
		return build.replaceVersion() == null ? build.append().merge(previous, current, spec, incoming)
			: new DatasetCorrection(store, a.tenant(), previous).replace(build.replaceVersion(), build.append(), current, spec, incoming);
	}

	private String digest(Actor actor, Build build, Checked snapshot, List<DatasetReaders.Member> members) {
		String data = store.json.writeValueAsString(List.of(actor.tenant(), actor.uid(), actor.version(), build.spec(), snapshot, members));
		check(data.length() < 4000000, "数据集超过存储限制，请减少分析字段");
		return Store.hash(data);
	}

	private Snapshot baseline(Actor a, Head h) {
		return store.need(a.tenant(), "datasetValues", h.id() + ":" + h.version(), Snapshot.class);
	}

	private DatasetDelta.Report delta(Actor a, Spec spec, Checked checked) {
		var prior = expected(a, spec, false);
		if (prior == null) {
			return null;
		}
		var reason = DatasetDelta.reason(prior, spec, checked);
		if (!reason.isEmpty()) {
			return new DatasetDelta.Report(reason, false, 0, 0, 0, 0, List.of(), List.of());
		}
		var scope = DatasetScope.resolve(store, a, prior);
		boolean inspect = a.has("source:preview") && scope != null && !scope.limited();
		return new DatasetDelta(prior.spec(), spec).summary(baseline(a, prior), checked.snapshot(), inspect);
	}

	List<DatasetDelta.Line> compare(Actor a, DatasetDelta.Request request, HttpServletRequest req) {
		manage(a);
		a.require("source:preview");
		a.require("query:run");
		var build = request.dataset();
		check(build != null && build.spec() != null && build.spec().id() != null && build.digest() != null, "请先核对更新版本");
		var spec = build.spec();
		var prior = expected(a, spec, false);
		conflict(prior.active(), "上版已撤回，请刷新");
		permit(!DatasetScope.require(store, a, prior).limited());
		var checked = compute(a, build);
		var members = new DatasetReaders(access, a, req).verify(spec.readers());
		conflict(digest(a, build, checked, members).equals(build.digest()), "数据或配置已变化，请重新预览后核对");
		check(DatasetDelta.reason(prior, spec, checked).isEmpty(), "两版口径不一致，无法核对分组");
		var lines = new DatasetDelta(prior.spec(), spec).lines(baseline(a, prior), checked.snapshot(), request);
		access.confirm(req, a);
		expected(a, spec, false);
		return lines;
	}

	Preview preview(Actor a, Build build, HttpServletRequest req) {
		manage(a);
		var checked = compute(a, build);
		var members = new DatasetReaders(access, a, req).verify(build.spec().readers());
		var preview = new Preview(checked.snapshot().summary(), digest(a, build, checked, members), checked.changes(), checked.missingBaseline(),
			checked.missingFields(), checked.sourceChanges(), checked.transfer(), members, delta(a, build.spec(), checked), checked.receipt(), checked.batch(),
			DatasetQuality.evaluate(build.spec(), checked.snapshot()), DatasetQuality.changed(expected(a, build.spec(), false), build.spec()));
		access.confirm(req, a);
		return preview;
	}

	static int barrier(Store store, Actor a, Head head) {
		var rows = store.db.queryForList(
			"SELECT id FROM asset WHERE tenant=? AND kind='datasetVersion' AND id LIKE ? AND (owner_id<>? OR NOT EXISTS "
				+ "(SELECT 1 FROM asset s WHERE s.tenant=asset.tenant AND s.id=asset.id AND s.kind='datasetValues'))",
			String.class, a.tenant(), head.id() + ":%", a.uid());
		return rows.stream().mapToInt(id -> Integer.parseInt(id.substring(id.lastIndexOf(':') + 1))).max().orElse(0);
	}

	static void controls(Spec spec, Summary sum, Integer rows, String total, String calculatedTotal) {
		check(Objects.equals(rows, sum.rows()), "源端行数不一致，未发布");
		if (!sum.totals().isEmpty() && sum.totals().get(0).count() > 0) {
			check(control(total, sum.totals().get(0)), "首项度量合计与独立控制数不一致，未发布");
		}
		int derived = (int) spec.fields().stream().filter(Field::numeric).count();
		if (derived > 0 && sum.totals().size() > derived && sum.totals().get(derived).count() > 0) {
			check(control(calculatedTotal, sum.totals().get(derived)), "首项计算度量的合计与独立控制数不一致，未发布");
		}
	}

	private static boolean control(String value, Stat stat) {
		return value != null && value.matches("[+-]?[0-9]{1,26}(\\.[0-9]{1,8})?") && new BigDecimal(value).compareTo(stat.sum()) == 0;
	}

	Head publish(Actor a, Build build, boolean withdraw, HttpServletRequest req) {
		manage(a);
		a.require("source:publish");
		long tenant = a.tenant();
		Spec spec = build.spec();
		if (withdraw) {
			check(build.append() == null && build.replaceVersion() == null && build.batchAction() == null, "批次操作不能同时撤回");
			access.confirm(req, a);
			return tx.execute(status -> {
				Head old = expected(a, spec, true);
				conflict(old != null && old.active(), "数据集已撤回");
				var next = new Head(old.id(), old.version() + 1, old.owner(), old.spec(), old.summary(), old.digest(), false, Instant.now(), null);
				save(tenant, a.uid(), next, null);
				return next;
			});
		}
		var checked = compute(a, build);
		Snapshot snapshot = checked.snapshot();
		var sum = checked.batch() == null ? snapshot.summary() : checked.batch();
		var members = new DatasetReaders(access, a, req).verify(spec.readers());
		String signature = digest(a, build, checked, members);
		conflict(signature.equals(build.digest()), "数据或定义已变化，请重新核对源列类型和数据");
		conflict(build.batchAction() == null || signature.equals(build.batchReview()), "请确认批次及发布后的数据范围");
		conflict(build.replaceVersion() == null || signature.equals(build.correctionReview()), "请确认更正批次和保留范围");
		conflict(checked.changes().isEmpty() || signature.equals(build.typeReview()), "源列类型有变化，请核对并确认本次变更");
		conflict(checked.missingFields().isEmpty() || signature.equals(build.mappingReview()), "原字段缺失，请核对并确认本次匹配或移除");
		conflict(checked.sourceChanges().isEmpty() || signature.equals(build.sourceReview()), "连接版本已变化，请核对并确认本次连接变更");
		if (checked.transfer() != null) {
			conflict(signature.equals(build.transferReview()), "来源连接已更换，请先核对迁移清单");
			conflict(spec.readers().isEmpty() || signature.equals(build.readerReview()), "请单独核对新连接的授权读者");
		}
		var quality = DatasetQuality.evaluate(spec, snapshot);
		check(quality == null || quality.passed(), "发布质量规则未通过，请检查唯一键、必填字段和日期范围");
		controls(spec, sum, build.rows(), build.total(), build.calculatedTotal());
		access.confirm(req, a);
		return tx.execute(status -> {
			var refs = new TreeMap<>(new DatasetRelations(spec).sources());
			var origins = new TreeMap<String, DatasetLineage.Identity>();
			refs.forEach((key, ref) -> origins.put(key, DatasetLineage.Identity.of(source(tenant, ref, true))));
			var before = expected(a, spec, true);
			conflict(!DatasetQuality.changed(before, spec) || signature.equals(build.qualityReview()), "质量规则已更改或取消，请核对后确认");
			conflict(before == null || spec.readers().isEmpty() || DatasetScope.state(store, tenant, before).revision().isEmpty(), "已启用行列权限，请清空指定读者并在发布后重新授权");
			String id = before == null ? Store.id() : before.id();
			var head = new Head(id, spec.version() + 1, Long.toString(a.uid()), spec, snapshot.summary(), signature, true, Instant.now(), checked.receipt());
			save(tenant, a.uid(), head, snapshot);
			if (checked.part() != null) {
				store.put(tenant, DatasetCorrection.KIND, id + ":" + head.version(), a.uid(), checked.part());
			}
			store.put(tenant, DatasetSchema.KIND, id, a.uid(), checked.schema());
			store.put(tenant, DatasetLineage.KIND, id + ":" + head.version(), a.uid(), new DatasetLineage.Origins(origins));
			return head;
		});
	}

	void save(long tenant, long user, Head head, Snapshot snap) {
		String key = head.id() + ":" + head.version();
		// 原有安装只记录最新类型。在替换前归档，升级前更早的版本不猜测类型。
		var schema = store.get(tenant, DatasetSchema.KIND, head.id(), DatasetSchema.class);
		if (schema != null && schema.version() == head.version() - 1) {
			store.put(tenant, DatasetRestore.SCHEMA, head.id() + ":" + schema.version(), user, schema);
		}
		if (snap != null) {
			store.put(tenant, "datasetValues", key, user, snap);
		}
		store.put(tenant, "datasetVersion", key, user, head);
		store.put(tenant, HEAD, head.id(), user, head);
	}

	static String operation(String text, String fallback) {
		var requested = new java.util.HashSet<String>();
		if (text.contains("平均")) {
			requested.add("avg");
		}
		if (text.contains("最大") || text.contains("最高")) {
			requested.add("max");
		}
		if (text.contains("最小") || text.contains("最低")) {
			requested.add("min");
		}
		if (text.contains("合计") || text.contains("总和") || text.contains("求和")) {
			requested.add("sum");
		}
		check(requested.size() <= 1, "请一次指定一种汇总方式");
		return requested.isEmpty() ? fallback : requested.iterator().next();
	}

	private static String number(Stat stat, int count, String op) {
		return "count".equals(op) ? Integer.toString(count) : stat.result(op);
	}

	Frame open(Actor actor, Selection pick) {
		check(pick.id() != null, "请选择数据集");
		var f = current(actor, pick.id());
		var head = f.head();
		var scope = f.scope();
		conflict(head.version() == pick.version(), "数据集已更新，请重新选择数据集");
		conflict(scope.stamp.equals(Objects.toString(pick.scope(), "")), "数据授权已变更，请刷新数据集");
		scope.checkFilter(pick.filter());
		return f;
	}

	Frame current(Actor actor, String id) {
		Head head = store.need(actor.tenant(), HEAD, id, Head.class);
		var scope = DatasetScope.require(store, actor, head);
		return new Frame(head, scope, scope.filter(vocabulary.current(actor, head)).forQuery(), scope.filter(DatasetIndicators.catalog(store, actor, head)));
	}

	Snapshot snapshot(Actor actor, Frame frame) {
		var h = frame.head();
		return frame.scope().project(store.need(actor.tenant(), "datasetValues", h.id() + ":" + h.version(), Snapshot.class));
	}

	void confirm(Actor actor, Frame frame, HttpServletRequest req) {
		access.confirm(req, actor);
		var latest = verifyScope(actor, frame.head(), frame.scope(), req);
		conflict(frame.book().id().equals(vocabulary.current(actor, latest).id()), "业务词典已更新，请刷新数据集");
		conflict(frame.registry().id().equals(DatasetIndicators.catalog(store, actor, latest).id()), "指标目录已变化，请刷新数据集");
	}

	Answer ask(Actor actor, Selection pick, String text, HttpServletRequest req) {
		var f = open(actor, pick);
		if (pick.vocabulary() != null || text != null && !text.isBlank() && !f.book().terms().isEmpty()) {
			conflict(f.book().id().equals(pick.vocabulary()), "业务词典已更新，请刷新数据集");
		}
		// 先识别失效目录，避免将上版别名误报为无法识别。
		boolean question = text != null && !text.isBlank();
		var registry = f.registry();
		if (pick.indicators() != null || question && !registry.items().isEmpty()
			|| registry.items().stream().anyMatch(p -> p.rule().name().equals(pick.measure()))) {
			conflict(registry.id().equals(pick.indicators()), "指标目录已变化，请刷新数据集");
		}
		var parsed = question ? f.scanner().parse(text) : null;
		var plan = registry.items().stream().filter(p -> p.rule().name().equals(parsed == null ? pick.measure() : parsed.measure())).findFirst();
		var snapshot = snapshot(actor, f);
		var answer = plan.isPresent() ? indicator(f.scope().view, pick, parsed, snapshot, plan.get()) : evaluate(f.scope().view, pick, parsed, snapshot);
		confirm(actor, f, req);
		return answer;
	}

	Answer indicator(Head h, Selection pick, DatasetQuestion.Parsed parsed, Snapshot snapshot, IndicatorMath.Plan plan) {
		return countedIndicator(h, pick, parsed, snapshot, plan).answer();
	}

	Aggregate countedIndicator(Head h, Selection pick, DatasetQuestion.Parsed parsed, Snapshot snapshot, IndicatorMath.Plan plan) {
		check(parsed == null ? "metric".equals(pick.op()) : parsed.op().isEmpty(), "指标已固定计算规则，不能再指定汇总方式");
		String group = parsed == null ? pick.group() : parsed.group();
		var counted = new IndicatorMath(h, snapshot).counted(plan, group, pick.filter(), pick.value(), parsed == null ? pick.column() : parsed.column());
		var report = counted.report();
		var rows = report.groups().stream().map(line -> new Row(line.label(), line.value(), line.rows())).toList();
		return new Aggregate(new Answer(plan.rule().name(), "metric", group, report.total().value(), report.total().rows(), rows, h.version(),
			parsed == null ? List.of() : parsed.hits(), new Calculation(plan, report), counted.cross()), counted.stat());
	}

	static Answer evaluate(Head head, Selection pick, DatasetQuestion.Parsed parsed, Snapshot snapshot) {
		return aggregate(head, pick, parsed, snapshot).answer();
	}

	static Aggregate aggregate(Head head, Selection pick, DatasetQuestion.Parsed parsed, Snapshot snapshot) {
		var dims = head.spec().outputs().stream().filter(f -> !f.numeric()).toList();
		var metrics = head.spec().outputs().stream().filter(Field::numeric).toList();
		var labels = dims.stream().map(Field::label).toList();
		String measure = parsed == null ? pick.measure() : parsed.measure();
		String group = parsed == null ? pick.group() : parsed.group();
		String op = parsed == null ? pick.op() : parsed.op();
		var fixed = new java.util.HashMap<Integer, Definitions.Condition>();
		if (parsed != null) {
			for (var condition : parsed.conditions()) {
				int index = labels.indexOf(condition.field());
				check(index >= 0 && fixed.put(index, condition) == null, "业务规则绑定的字段不可用或重复");
			}
		}
		int at = metrics.stream().map(Field::label).toList().indexOf(measure);
		boolean count = "记录数".equals(measure);
		check(count || at >= 0, "度量不可用");
		if (count) {
			op = "count";
		} else if (op == null || op.isEmpty()) {
			op = metrics.get(at).op();
		}
		check(count || DatasetModel.OPS.contains(op), "不支持此聚合方式");
		int by = labels.indexOf(group);
		int filter = labels.indexOf(pick.filter());
		check(group != null && (group.isEmpty() || by >= 0), "分组字段已变化");
		check(pick.filter() != null && (pick.filter().isEmpty() || filter >= 0 && pick.value() != null && !pick.value().isBlank()), "请选择可用筛选字段并填写条件");
		check(!fixed.containsKey(filter) || fixed.get(filter).includes(pick.value().strip()), "手工筛选与术语条件冲突，请调整筛选值");
		String column = parsed == null ? pick.column() : parsed.column();
		var selected = new ArrayList<DatasetModel.Group>();
		Map<String, Stat> sums = new TreeMap<>(java.util.Comparator.nullsLast(String::compareTo));
		Map<String, Integer> sizes = new java.util.HashMap<>();
		int rows = 0;
		var total = DatasetModel.EMPTY;
		for (var item : snapshot.groups()) {
			if (!fixed.isEmpty() && fixed.entrySet().stream().anyMatch(c -> !c.getValue().includes(item.dimensions().get(c.getKey())))) {
				continue;
			}
			if (filter >= 0 && !pick.value().strip().equals(item.dimensions().get(filter))) {
				continue;
			}
			if (column != null) {
				selected.add(item);
			}
			String label = by < 0 ? "合计" : item.dimensions().get(by);
			Stat value = count ? DatasetModel.EMPTY : item.values().get(at);
			total = total.combine(value);
			sums.merge(label, value, Stat::combine);
			sizes.merge(label, item.rows(), Integer::sum);
			rows += item.rows();
		}
		List<Row> result = new ArrayList<>();
		for (var entry : sums.entrySet()) {
			int size = sizes.get(entry.getKey());
			result.add(new Row(entry.getKey(), number(entry.getValue(), size, op), size));
		}
		String operation = op;
		var cross = DatasetCross.build(labels, group, column, selected, (label, items, axes) -> {
			int size = 0;
			var sum = DatasetModel.EMPTY;
			for (var entry : items) {
				size += entry.rows();
				if (!count) {
					sum = sum.combine(entry.values().get(at));
				}
			}
			return new Row(label, number(sum, size, operation), size);
		});
		return new Aggregate(
			new Answer(measure, op, group, number(total, rows, op), rows, result, head.version(), parsed == null ? List.of() : parsed.hits(), null, cross),
			count ? null : total);
	}

	// 仅供服务端核验有效值数及平均值分母，普通问数响应不附加底层统计量。
	record Aggregate(Answer answer, Stat stat) {
	}

	record Usage(boolean restricted, String stamp) {
	}

	record Directory(List<Head> datasets, Map<String, Usage> usage) {
	}

	record Frame(Head head,DatasetScope scope,Vocabulary.Book book,DatasetIndicators.Catalog registry){
        DatasetQuestion scanner(){
            return new DatasetQuestion(scope.view.spec().outputs(), book.terms(), registry.items());
        }
    }

	record Build(Spec spec, String file, String lookupFile, String digest, Integer rows, String total, Map<String, String> files, String calculatedTotal,
		String typeReview, String mappingReview, String sourceReview, String transferReview, String readerReview, DatasetAppend append, Integer replaceVersion,
		String correctionReview, DatasetCorrection.Action batchAction, String batchReview, String qualityReview) {
	}

	record Checked(Snapshot snapshot, DatasetSchema schema, List<DatasetSchema.Change> changes, boolean missingBaseline,
		List<DatasetSchema.Missing> missingFields, List<DatasetRelations.Revision> sourceChanges, DatasetTransfer.Review transfer,
		DatasetAppend.Receipt receipt, Summary batch, DatasetCorrection.Part part) {
	}

	record Preview(Summary summary, String digest, List<DatasetSchema.Change> typeChanges, boolean missingBaseline, List<DatasetSchema.Missing> missingFields,
		List<DatasetRelations.Revision> sourceChanges, DatasetTransfer.Review transfer, List<DatasetReaders.Member> members, DatasetDelta.Report delta,
		DatasetAppend.Receipt receipt, Summary batch, DatasetQuality.Report quality, boolean qualityChanged) {
	}

	record Head(String id, int version, String owner, Spec spec, Summary summary, String digest, boolean active, Instant time, DatasetAppend.Receipt receipt) {
	}

	record Attribute(String label, String role, String op) {
	}

	record Choice(String id, int version, String name, List<Attribute> fields, Instant time, Vocabulary.Book vocabulary, DatasetIndicators.Catalog indicators,
		String scope, List<String> masked, boolean managed, boolean owner) {
	}

	record Selection(String id, int version, String measure, String op, String group, String filter, String value, String vocabulary, String indicators, String scope,
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String column) {
		Selection(String id, int version, String measure, String op, String group, String filter, String value, String vocabulary, String indicators, String scope) {
			this(id, version, measure, op, group, filter, value, vocabulary, indicators, scope, null);
		}

		Selection {
			if ("".equals(column)) {
				column = null;
			}
		}

		Selection(String id, int version, String measure, String op, String group, String filter, String value, String vocabulary, String indicators) {
			this(id, version, measure, op, group, filter, value, vocabulary, indicators, null);
		}

		Selection(String id, int version, String measure, String op, String group, String filter, String value, String vocabulary) {
			this(id, version, measure, op, group, filter, value, vocabulary, null);
		}

		Selection(String id, int version, String measure, String op, String group, String filter, String value) {
			this(id, version, measure, op, group, filter, value, null);
		}
	}

	record Row(String label, String value, int rows) {
	}

	record Calculation(IndicatorMath.Plan plan, IndicatorMath.Report report) {
	}

	record Answer(String measure, String op, String group, String total, int rows, List<Row> groups, int version, List<DatasetQuestion.Hit> hits,
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Calculation calculation,
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) DatasetCross.Table cross) {
	}
}
