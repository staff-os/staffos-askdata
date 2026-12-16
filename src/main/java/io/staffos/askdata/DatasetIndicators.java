
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import static io.staffos.askdata.Store.permit;

import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.Datasets.Head;
import io.staffos.askdata.IndicatorMath.Plan;
import io.staffos.askdata.IndicatorMath.Report;
import io.staffos.askdata.IndicatorMath.Rule;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** 数据集指标独立送审。发布时固定每个操作数的计划，避免后续修改子项改变已有口径。 */
@Component
class DatasetIndicators {
	private static final String LIVE = "indicatorLive";
	private static final String DRAFT = "indicatorDraft";
	private static final String PENDING = "indicatorReview";
	static final String HISTORY = "indicatorHistory";
	private final Store store;
	private final Access access;
	private final Vocabulary vocabulary;

	DatasetIndicators(Store store, Access access, Vocabulary vocabulary) {
		this.store = store;
		this.access = access;
		this.vocabulary = vocabulary;
	}

	static Catalog catalog(Store store, Actor a, Head h) {
		return IndicatorValidity.effective(registered(store, a, h), IndicatorValidity.now());
	}

	static Catalog registered(Store store, Actor a, Head h) {
		if (!a.has("definition:read")) {
			return Catalog.EMPTY;
		}
		return Objects.requireNonNullElse(store.get(a.tenant(), LIVE, key(h), Catalog.class), Catalog.EMPTY);
	}

	private static String key(Head h) {
		return h.id() + ":" + h.version();
	}

	private List<Ticket> list(Actor a, Head h, String kind) {
		return store.db.query("SELECT content FROM asset WHERE tenant=? AND kind=? AND id LIKE ? ORDER BY modified DESC LIMIT 100",
			(rs, i) -> store.json.readValue(rs.getString(1), Ticket.class), a.tenant(), kind, key(h) + ":%");
	}

	Object workspace(Actor a, String id, HttpServletRequest req) {
		Head h = vocabulary.resolve(a, id, false);
		boolean edit = vocabulary.editor(a, h);
		var out = new HashMap<String, Object>();
		out.put("edit", edit);
		out.put("version", h.version());
		var at = IndicatorValidity.now();
		var full = registered(store, a, h);
		var active = IndicatorValidity.effective(full, at);
		out.put("live", active);
		if (edit || a.has("definition:approve")) {
			out.put("registered", new Catalog(full.id(), full.items()));
			out.put("asOf", at);
		}
		if (edit) {
			out.put("drafts", list(a, h, DRAFT));
			var previous = IndicatorTransfer.find(store, a.tenant(), h, LIVE);
			if (previous != null) {
				out.put("previous", previous.overview());
			}
			out.put("options", Vocabulary.options(h, store.need(a.tenant(), "datasetValues", key(h), DatasetModel.Snapshot.class)));
		}
		if (edit || a.has("definition:approve")) {
			out.put("pending", list(a, h, PENDING));
			out.put("history", list(a, h, HISTORY));
		}
		access.confirm(req, a);
		conflict(h.version() == vocabulary.resolve(a, id, false).version(), "数据集版本已变化，请刷新");
		return out;
	}

	private static boolean bounded(String s, int n) {
		return s != null && s.length() <= n;
	}

	private static void bounds(Rule r) {
		check(r != null && r.code() != null && r.code().matches("[a-z][a-z0-9_]{0,31}"), "指标编码以小写字母开头，限 32 位小写字母、数字和下划线");
		check(bounded(r.name(), 32) && bounded(r.domain(), 74) && bounded(r.owner(), 40) && bounded(r.description(), 160) && bounded(r.unit(), 16),
			"请检查名称、分类、负责人、定义和单位");
		check(r.aliases().size() <= 10 && r.aliases().stream().allMatch(w -> bounded(w, 32)), "最多 10 个指标同义词，每个最多 32 字");
		check(bounded(r.op(), 12) && bounded(r.left(), 40) && bounded(r.right(), 40) && r.axes() != null && r.axes().size() <= 24
			&& r.axes().stream().allMatch(x -> bounded(x, 32)), "请检查指标公式与维度");
		check(r.atTime() ? bounded(r.timeField(), 32) && !r.timeField().isBlank() : r.timeField() == null, "请核对取数时间字段，仅时点指标需要配置");
		check(r.condition() == null || r.predicate() == null, "不能同时使用单条件和条件组");
		var range = r.scope();
		if (range != null) {
			check("filter".equals(r.op()), "仅衍生指标可以设置条件");
			range.bounds(1);
		}
		if (r.validity() != null) {
			r.validity().bounds();
		}
		check(r.scale() >= 0 && r.scale() <= 6, "小数位需为 0 到 6");
	}

	private static boolean duplicate(Rule a, Rule b) {
		return a.op().equals(b.op()) && Objects.equals(a.timeField(), b.timeField()) && a.rangeKey().equals(b.rangeKey())
			&& (a.left().equals(b.left()) && a.right().equals(b.right()) || "add".equals(a.op()) && a.left().equals(b.right()) && a.right().equals(b.left()));
	}

	private void validate(Actor a, Head h, Catalog registry, Rule r) {
		check(DatasetModel.validLabel(r.name()) && !DatasetQuestion.reserved(r.name()), "指标名称无效或为保留字");
		check(!r.domain().isBlank() && !r.description().isBlank() && !r.owner().isBlank() && !r.unit().isBlank(), "请填写指标分类、业务定义、负责人和单位");
		var words = new java.util.HashSet<String>();
		var terms = vocabulary.current(a, h).terms();
		for (String word : r.words()) {
			check(DatasetModel.validLabel(word) && !DatasetQuestion.reserved(word), "指标同义词无效，请避开保留字、空格和特殊符号");
			check(words.add(word), "「" + word + "」在名称或同义词中重复");
			check(h.spec().outputs().stream().noneMatch(f -> word.equals(f.label())), "「" + word + "」与字段重名");
			check(terms.stream().noneMatch(t -> t.words().contains(word)), "「" + word + "」与术语或同义词重名");
		}
		if (!r.aliases().isEmpty()) {
			var existing = new DatasetQuestion(h.spec().outputs(), terms, registry.reserved().stream().filter(p -> !p.rule().code().equals(r.code())).toList());
			for (String alias : r.aliases()) {
				check(!DialogueParser.command(alias) && !existing.accepts(alias), "「" + alias + "」与问数指令或已有问法冲突");
			}
		}
		for (Plan p : registry.reserved()) {
			if (!p.rule().code().equals(r.code())) {
				for (String word : p.rule().words()) {
					check(!words.contains(word), "「" + word + "」已用于指标「" + p.rule().name() + "」");
				}
				check(!duplicate(p.rule(), r), "与「" + p.rule().name() + "」的计算口径重复");
			}
		}
		check(registry.items().size() < 64 || registry.find(r.code()) != null, "单个数据集最多 64 个生效指标");
	}

	private void editing(Actor a, Head h, Form form) {
		permit(vocabulary.editor(a, h));
		bounds(form.rule());
		check(bounded(form.group(), 32) && bounded(form.origin(), 36) && bounded(form.stamp(), 64), "试算参数无效");
		var old = store.get(a.tenant(), DRAFT, key(h) + ":" + form.rule().code(), Ticket.class);
		conflict(form.version() == h.version() && Objects.equals(form.revision(), old == null ? "" : old.id()), "数据集或草稿已有更新");
		conflict(store.get(a.tenant(), PENDING, key(h) + ":" + form.rule().code(), Ticket.class) == null, "同编码指标正在审核");
		conflict(old == null || Objects.equals(old.form().transfer(), form.transfer()), "草稿来源已变化，请刷新");
	}

	private IndicatorTransfer.Original original(Actor a, Head h, Form f) {
		return f.transfer() == null ? null : IndicatorTransfer.require(store, a.tenant(), h, LIVE, f, registered(store, a, h));
	}

	private Plan prepare(Actor a, Head h, Form f, String ticketId, IndicatorTransfer.Original original) {
		var registry = registered(store, a, h);
		Rule r = f.rule();
		var prev = registry.find(r.code());
		conflict(Objects.equals(f.base(), prev == null ? "" : prev.id()), "生效指标已更新，请刷新");
		validate(a, h, registry, r);
		int version = prev == null ? 1 : prev.version() + 1;
		if (!f.origin().isEmpty()) {
			a.require("definition:restore");
			var historical = store.need(a.tenant(), HISTORY, key(h) + ":" + f.origin(), Ticket.class);
			check("已发布".equals(historical.state()) && r.equals(historical.plan().rule().during(r.validity())), "恢复时须使用原始定义");
			return new Plan(ticketId, version, r, historical.plan().left(), historical.plan().right());
		}
		boolean binary = IndicatorMath.BINARY.contains(r.op());
		check(binary == !r.right().isEmpty(), "请检查右侧指标");
		Plan left = binary || "filter".equals(r.op()) ? registry.require(r.left()) : null;
		Plan right = binary ? registry.require(r.right()) : null;
		var plan = new Plan(ticketId, version, r, left, right);
		if (original != null) {
			original.verify(plan);
		}
		return plan;
	}

	private Simulation simulate(Actor a, Head h, Plan p, String group) {
		var engine = new IndicatorMath(h, store.need(a.tenant(), "datasetValues", key(h), DatasetModel.Snapshot.class));
		engine.validate(p);
		String at = IndicatorValidity.now();
		IndicatorValidity.validate(p, at);
		return new Simulation(engine.run(p, group, "", ""), IndicatorImpact.evaluate(engine, registered(store, a, h), p, at));
	}

	private String stamp(Actor a, Head h, Form f, Plan plan, IndicatorImpact impact) {
		var content = List.of(a.tenant(), a.uid(), a.version(), key(h), h.digest(), f.base(), f.group(), f.origin(), f.revision(), plan, impact);
		return Store.hash(store.json.writeValueAsString(f.transfer() == null ? content : List.of(content, f.transfer())));
	}

	Object preview(Actor a, String id, Form f, HttpServletRequest req) {
		var h = vocabulary.resolve(a, id, false);
		editing(a, h, f);
		var original = original(a, h, f);
		var plan = prepare(a, h, f, "", original);
		var result = simulate(a, h, plan, f.group());
		var out = new HashMap<String, Object>();
		if (original != null) {
			out.put("priorTotal", original.total(store, a.tenant()));
		}
		access.confirm(req, a);
		conflict(h.version() == vocabulary.resolve(a, id, false).version(), "数据集版本已变化，请刷新");
		out.putAll(Map.of("stamp", stamp(a, h, f, plan, result.impact()), "plan", plan, "report", result.report(), "impact", result.impact()));
		return out;
	}

	Object change(Actor a, String id, Form f, String action, HttpServletRequest req) {
		var h = vocabulary.resolve(a, id, true);
		editing(a, h, f);
		String dest = key(h) + ":" + f.rule().code();
		access.confirm(req, a);
		if ("discard".equals(action)) {
			store.remove(a.tenant(), DRAFT, dest);
			return Map.of("discarded", true);
		}
		boolean draft = "draft".equals(action);
		check(draft || "submit".equals(action), "请选择草稿或送审");
		var original = original(a, h, f);
		String tid = Store.id();
		Plan plan = null;
		Report report = null;
		IndicatorImpact impact = null;
		if (!draft) {
			a.require("definition:preview");
			var checked = prepare(a, h, f, "", original);
			var result = simulate(a, h, checked, f.group());
			impact = result.impact();
			conflict(stamp(a, h, f, checked, impact).equals(f.stamp()), "指标或下游引用有变化，请重新试算");
			plan = new Plan(tid, checked.version(), checked.rule(), checked.left(), checked.right());
			report = result.report();
		}
		var entry = new Ticket(tid, Long.toString(a.uid()), Instant.now(), f, plan, report, draft ? "草稿" : "待复核", null, null, null, impact);
		store.put(a.tenant(), draft ? DRAFT : PENDING, dest, a.uid(), entry);
		if (!draft) {
			store.remove(a.tenant(), DRAFT, dest);
		}
		return entry;
	}

	Object decide(Actor a, String id, Decision v, HttpServletRequest req) {
		Head h = vocabulary.resolve(a, id, true);
		String dest = key(h) + ":" + v.code();
		var p = store.need(a.tenant(), PENDING, dest, Ticket.class);
		conflict(h.version() == v.version() && p.id().equals(v.id()), "待审单或数据集已更新");
		permit(!p.author().equals(Long.toString(a.uid())));
		check(v.approve() != null && bounded(v.reason(), 160) && (v.approve() || !v.reason().isBlank()), "退回时请填写原因，最多 160 字");
		access.confirm(req, a);
		if (v.approve()) {
			Plan checked = prepare(a, h, p.form(), p.id(), original(a, h, p.form()));
			var result = simulate(a, h, checked, p.form().group());
			conflict(checked.equals(p.plan()) && result.report().equals(p.report()), "试算结果已变化，请退回修改");
			// 升级前的申请不含影响快照，仍按原有计划与主试算核对。
			conflict(p.impact() == null || p.impact().equals(result.impact()), "下游引用或供数版本已变化，请退回重新试算");
			var previous = registered(store, a, h);
			BoardBindings.archive(store, a, h, previous);
			var at = IndicatorValidity.now();
			IndicatorValidity.validate(checked, at);
			store.put(a.tenant(), LIVE, key(h), a.uid(), IndicatorValidity.publish(previous, checked, at));
		}
		var done = new Ticket(p.id(), p.author(), p.time(), p.form(), p.plan(), p.report(), v.approve() ? "已发布" : "已退回", v.reason(), Long.toString(a.uid()),
			Instant.now(), p.impact());
		store.put(a.tenant(), HISTORY, key(h) + ":" + p.id(), a.uid(), done);
		store.remove(a.tenant(), PENDING, dest);
		if (!v.approve()) {
			store.put(a.tenant(), DRAFT, dest, Long.parseLong(p.author()), done);
		}
		return done;
	}

	record Form(int version, String base, String revision, String origin, Rule rule, String group, String stamp,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) IndicatorTransfer.Link transfer) {
        Form(int version,String base,String revision,String origin,Rule rule,String group,String stamp){
            this(version,base,revision,origin,rule,group,stamp,null);
        }
	}

	record Decision(String code, String id, int version, Boolean approve, String reason) {
	}

	private record Simulation(Report report, IndicatorImpact impact) {
	}

	record Ticket(String id, String author, Instant time, Form form, Plan plan, Report report, String state, String reason, String reviewer, Instant reviewed,
		IndicatorImpact impact) {
	}

	record Catalog(String id, List<Plan> items,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY) List<Plan> bridges) {
        Catalog(String id, List<Plan> items) {
            this(id, items, List.of());
        }

        Catalog {
            bridges = bridges == null ? List.of() : bridges;
        }

        List<Plan> reserved() {
            return java.util.stream.Stream.concat(items.stream(), bridges.stream()).toList();
        }

        static final Catalog EMPTY = new Catalog("", List.of());

        Plan find(String code) {
            return items.stream().filter(p -> p.rule().code().equals(code)).findFirst().orElse(null);
        }

        Plan require(String id) {
            var plan = items.stream().filter(p -> p.id().equals(id)).findFirst();
            conflict(plan.isPresent(), "依赖指标未发布或已换版，请重新选择");
            return plan.get();
        }
    }
}
