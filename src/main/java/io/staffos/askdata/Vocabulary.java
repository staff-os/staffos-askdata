
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import static io.staffos.askdata.Store.permit;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.Datasets.Head;
import io.staffos.askdata.DatasetModel.Snapshot;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** 词典按数据集版本隔离。可见内容、编辑草稿和送审单分别保存。 */
@Component
class Vocabulary {
	private static final String LIVE = "datasetVocabulary";
	private static final String PENDING = "vocabularyPending";
	private static final String DRAFT = "vocabularyDraft";
	private static final String HISTORY = "vocabularyHistory";
	final Store store;
	final Access access;

	Vocabulary(Store store, Access access) {
		this.store = store;
		this.access = access;
	}

	private String key(Head h) {
		return h.id() + ":" + h.version();
	}

	Book current(Actor actor, Head h) {
		if (!actor.has("definition:read")) {
			return Book.EMPTY;
		}
		return Objects.requireNonNullElse(store.get(actor.tenant(), LIVE, key(h), Book.class), Book.EMPTY);
	}

	Head resolve(Actor a, String id, boolean lock) {
		a.require("definition:read");
		if (lock) {
			store.db.queryForList("SELECT id FROM asset WHERE tenant=? AND kind=? AND id=? FOR UPDATE", String.class, a.tenant(), Datasets.HEAD, id);
		}
		Head h = store.need(a.tenant(), Datasets.HEAD, id, Head.class);
		permit(SourceController.fullScope(a) && !DatasetScope.require(store, a, h).limited());
		return h;
	}

	boolean editor(Actor a, Head h) {
		return h.owner().equals(Long.toString(a.uid())) && a.has("definition:edit");
	}

	private Ticket ticket(Actor a, Head h, String kind) {
		return store.get(a.tenant(), kind, key(h), Ticket.class);
	}

	Object workspace(Actor a, String id, HttpServletRequest request) {
		var h = resolve(a, id, false);
		boolean edit = editor(a, h);
		var result = new java.util.HashMap<String, Object>();
		result.put("version", h.version());
		var live = current(a, h);
		result.put("live", live);
		result.put("edit", edit);
		if (edit) {
			if (a.has("source:read") && a.has("source:manage") && a.has("source:inspect") && a.has("source:validate")) {
				result.put("lineage", DatasetLineage.describe(store, a.tenant(), h));
			}
			if (live.version() > 1 && a.has("definition:restore") && a.has("definition:preview")) {
				var last = store.get(a.tenant(), HISTORY, key(h) + ":" + live.id(), Ticket.class);
				if (last != null) {
					result.put("prior", last.form().base());
				}
			}
			result.put("draft", ticket(a, h, DRAFT));
			var snapshot = store.need(a.tenant(), "datasetValues", key(h), Snapshot.class);
			result.put("options", options(h, snapshot));
			if (live.version() == 0 && result.get("draft") == null && ticket(a, h, PENDING) == null) {
				var source = VocabularyTransfer.find(store, a.tenant(), h, LIVE);
				if (source != null) {
					result.put("previous", source.book());
					result.put("previousVersion", source.version());
					result.put("previousFields", source.fields());
				}
			}
		}
		if (edit || a.has("definition:approve")) {
			var pending = ticket(a, h, PENDING);
			result.put("pending", pending);
			if (pending != null && (a.has("definition:approve") || a.has("definition:preview"))) {
				conflict(live.id().equals(pending.form().base()) && pending.form().version() == h.version(), "待审词典已变更，请刷新");
				var snapshot = store.need(a.tenant(), "datasetValues", key(h), Snapshot.class);
				result.put("pendingImpact", VocabularyImpact.inspect(live, h, snapshot, pending.form().question(), pending.sample()));
			}
			var history = store.db.query("SELECT content FROM asset WHERE tenant=? AND kind=? AND id LIKE ? ORDER BY modified DESC LIMIT 12",
				(r, i) -> store.json.readValue(r.getString(1), Ticket.class), a.tenant(), HISTORY, key(h) + ":%");
			result.put("history", history);
		}
		access.confirm(request, a);
		conflict(resolve(a, id, false).version() == h.version() && live.id().equals(current(a, h).id()), "数据集或词典已更新，请刷新");
		if (result.containsKey("pendingImpact")) {
			conflict(Objects.equals(result.get("pending"), ticket(a, h, PENDING)), "待审词典已变更，请刷新");
		}
		return result;
	}

	static Map<String, List<String>> options(Head h, Snapshot snapshot) {
		var options = new java.util.TreeMap<String, List<String>>();
		var dims = h.spec().outputs().stream().filter(field -> !field.numeric()).toList();
		for (int i = 0; i < dims.size(); i++) {
			int index = i;
			options.put(dims.get(i).label(),
				snapshot.groups().stream().map(g -> g.dimensions().get(index)).filter(v -> valid(v, 120)).distinct().limit(100).sorted().toList());
		}
		return options;
	}

	private static boolean valid(String s, int max) {
		return s != null && !s.isBlank() && s.equals(s.strip()) && s.length() <= max;
	}

	private static void bounded(List<Term> terms) {
		check(terms != null && terms.size() <= 48, "每版最多维护 48 条业务术语");
		for (Term t : terms) {
			check(t != null && t.name() != null && t.name().length() <= 32 && t.domain() != null && t.domain().length() <= 74 && t.field() != null
				&& t.field().length() <= 32 && t.objectName() != null && t.objectName().length() <= 32 && t.description() != null
				&& t.description().length() <= 160, "请检查业务域、对象、术语名称与释义长度");
			if (t.guide() != null) {
				t.guide().checkLengths();
			}
			check(t.aliases() != null && t.aliases().size() <= 10 && t.aliases().stream().allMatch(w -> w != null && w.length() <= 32), "最多 10 个同义词，每个最多 32 字");
			check(t.additional() == null || t.additional().size() <= 3 && (t.additional().isEmpty() || t.condition() != null), "请从首条条件开始，最多同时限定四个维度");
			for (var c : t.conditions()) {
				check(c != null && c.field() != null && c.value() != null && c.field().length() <= 32 && c.value().length() <= 120, "筛选值最多 120 字");
				check(c.also() == null || c.also().size() < 20 && c.also().stream().allMatch(v -> v != null && v.length() <= 120), "同一维度最多 20 个值，每个不超过 120 字");
			}
		}
	}

	static void validate(Head head, List<Term> terms, Snapshot snapshot) {
		bounded(terms);
		var fields = head.spec().outputs();
		var names = new HashSet<String>();
		fields.forEach(f -> names.add(f.label()));
		var dims = fields.stream().filter(f -> !f.numeric()).map(DatasetModel.Field::label).toList();
		for (var t : terms) {
			if (t.guide() != null) {
				t.guide().complete(t.name());
			}
			String[] levels = t.domain().split("/", -1);
			check(levels.length <= 3 && java.util.Arrays.stream(levels).allMatch(x -> valid(x, 24) && x.chars().noneMatch(Character::isISOControl)),
				"「" + t.name() + "」的业务域最多三级，每级 1～24 字，不能有空层、控制字符或首尾空格");
			check(valid(t.objectName(), 32) && valid(t.description(), 160), "「" + t.name() + "」请填写业务对象和业务释义");
			for (var w : t.words()) {
				check(DatasetModel.validLabel(w) && !DatasetQuestion.reserved(w), "名称或同义词无效，请避开记录数、汇总词、空格和特殊符号");
				check(names.add(w), "「" + w + "」与字段或其他说法重名，请换一种说法");
			}
			var field = fields.stream().filter(f -> f.label().equals(t.field())).findFirst();
			check(field.isPresent(), "请为「" + t.name() + "」选择本版已公开的字段");
			var used = new HashSet<String>();
			var matches = snapshot.groups();
			for (var c : t.conditions()) {
				int index = dims.indexOf(c.field());
				check(field.get().numeric() && index >= 0 && c.values().stream().allMatch(v -> valid(v, 120)), "只有度量可以附加条件，须选择维度并填写完整值");
				check(used.add(c.field()), "「" + t.name() + "」不能重复限定同一维度");
				var selected = new HashSet<>(c.values());
				check(selected.size() == c.values().size(), "「" + t.name() + "」的「" + c.field() + "」有重复值，请移除");
				snapshot.groups().forEach(g -> selected.remove(g.dimensions().get(index)));
				check(selected.isEmpty(), "「" + t.name() + "」的筛选值在本版数据中不存在，请核对「" + c.field() + "」");
				matches = matches.stream().filter(g -> c.includes(g.dimensions().get(index))).toList();
				check(!matches.isEmpty(), "「" + t.name() + "」的组合条件没有同时命中的记录，请核对各维度值");
			}
		}
	}

	private void baseline(Actor a, Head h, Form f) {
		permit(editor(a, h));
		conflict(f.version() == h.version() && current(a, h).id().equals(f.base()), "数据集或生效词典已更新，请刷新");
		check(f.question() != null && f.question().length() <= 120, "问题最多 120 字");
		bounded(f.terms());
		var draft = ticket(a, h, DRAFT);
		conflict(Objects.equals(draft == null ? "" : draft.id(), f.revision()), "草稿已变化，请刷新");
	}

	private String stamp(Actor a, Head h, Form f) {
		return Store.hash(store.json.writeValueAsString(List.of(a.tenant(), a.uid(), a.version(), key(h), f.base(), f.revision(), f.terms(), f.question())));
	}

	Object inspect(Actor actor, String id, VocabularyImport.Request input, HttpServletRequest request) {
		actor.require("query:run");
		var h = resolve(actor, id, false);
		check(input.form() != null, "缺少词典版本");
		baseline(actor, h, input.form());
		conflict(ticket(actor, h, PENDING) == null, "已有待审核版本，请等待审核结果");
		var snapshot = store.need(actor.tenant(), "datasetValues", key(h), Snapshot.class);
		var report = VocabularyImport.inspect(input, h, snapshot, terms -> checkedParser(actor, h, terms, snapshot, new ArrayList<>()));
		access.confirm(request, actor);
		var latest = resolve(actor, id, false);
		baseline(actor, latest, input.form());
		conflict(ticket(actor, latest, PENDING) == null, "已有待审核版本，请等待审核结果");
		return report;
	}

	private Head transferable(Actor a, String id, int version) {
		var h = resolve(a, id, false);
		permit(editor(a, h));
		conflict(h.version() == version && current(a, h).version() == 0 && ticket(a, h, DRAFT) == null && ticket(a, h, PENDING) == null,
			"数据集或词典已变化，请刷新后检查草稿与复核状态");
		return h;
	}

	Object transfer(Actor a, String id, VocabularyTransfer.Request input, HttpServletRequest request) {
		a.require("query:run");
		var h = transferable(a, id, input.version());
		var snapshot = store.need(a.tenant(), "datasetValues", key(h), Snapshot.class);
		var source = VocabularyTransfer.find(store, a.tenant(), h, LIVE);
		var report = VocabularyTransfer.inspect(source, input, h, snapshot);
		if (report.issues().isEmpty()) {
			checkedParser(a, h, report.terms(), snapshot, report.examples());
		}
		access.confirm(request, a);
		transferable(a, id, input.version());
		return report;
	}

	private DatasetQuestion checkedParser(Actor a, Head h, List<Term> terms, Snapshot snapshot, List<Example> examples) {
		validate(h, terms, snapshot);
		var indicators = DatasetIndicators.registered(store, a, h);
		for (var metric : indicators.reserved()) {
			for (String word : metric.rule().words()) {
				check(terms.stream().noneMatch(t -> t.words().contains(word)), "「" + word + "」与已发布指标或其同义词重名");
			}
		}
		var parser = new DatasetQuestion(h.spec().outputs(), terms);
		var pick = new Datasets.Selection(h.id(), h.version(), "", "", "", "", "");
		for (var term : terms) {
			boolean numeric = h.spec().outputs().stream().anyMatch(field -> field.numeric() && field.label().equals(term.field()));
			String example = numeric ? term.name() : "按" + term.name() + "统计记录数";
			var parsed = parser.parse(example);
			check(parsed.hits().size() == 1 && parsed.hits().get(0).term().equals(term), "「" + term.name() + "」的示例存在歧义，请调整名称");
			var answer = Datasets.evaluate(h, pick, parsed, snapshot);
			if (term.guide() != null) {
				example = term.guide().question();
				try {
					parsed = parser.parse(example);
					check(parsed.hits().stream().anyMatch(hit -> hit.term().equals(term)), "未命中本条术语或同义词");
					answer = Datasets.evaluate(h, pick, parsed, snapshot);
				} catch (ResponseStatusException ex) {
					if (ex.getStatusCode().value() != 422) {
						throw ex;
					}
					throw new ResponseStatusException(ex.getStatusCode(), "「" + term.name() + "」的示例问法不可用，" + ex.getReason());
				}
			}
			var word = parsed.hits().stream().filter(hit -> hit.term().equals(term)).findFirst().orElseThrow().word();
			examples.add(new Example(term.name(), example, word, answer.measure(), answer.op(), answer.group(), answer.rows(), answer.total()));
		}
		return parser;
	}

	private Datasets.Answer evaluate(Actor a, Head h, Form f, List<Example> examples) {
		return evaluate(a, h, f, examples, store.need(a.tenant(), "datasetValues", key(h), Snapshot.class));
	}

	private Datasets.Answer evaluate(Actor a, Head h, Form f, List<Example> examples, Snapshot snapshot) {
		var parser = checkedParser(a, h, f.terms(), snapshot, examples);
		var pick = new Datasets.Selection(h.id(), h.version(), "", "", "", "", "");
		var question = parser.parse(f.question());
		check(f.terms().isEmpty() || !question.hits().isEmpty(), "请使用词典中的名称或同义词试问");
		return Datasets.evaluate(h, pick, question, snapshot);
	}

	Object preview(Actor a, String id, Form f, HttpServletRequest request) {
		var h = resolve(a, id, false);
		baseline(a, h, f);
		var examples = new ArrayList<Example>();
		var live = current(a, h);
		var snapshot = store.need(a.tenant(), "datasetValues", key(h), Snapshot.class);
		var answer = evaluate(a, h, f, examples, snapshot);
		var impact = VocabularyImpact.inspect(live, h, snapshot, f.question(), answer);
		access.confirm(request, a);
		baseline(a, resolve(a, id, false), f);
		conflict(live.id().equals(f.base()), "生效词典已更新，请刷新");
		return Map.of("answer", answer, "stamp", stamp(a, h, f), "examples", examples, "impact", impact);
	}

	Object change(Actor a, String id, Form f, String action, HttpServletRequest request) {
		var h = resolve(a, id, true);
		baseline(a, h, f);
		var pending = ticket(a, h, PENDING);
		String key = key(h);
		conflict(pending == null, "已有待审核版本，请等待审核结果");
		access.confirm(request, a);
		if ("discard".equals(action)) {
			store.remove(a.tenant(), DRAFT, key);
			return Map.of("discarded", true);
		}
		boolean draft = "draft".equals(action);
		check(draft || "submit".equals(action), "请选择保存草稿或提交复核");
		Datasets.Answer sample = null;
		var examples = new ArrayList<Example>();
		if (!draft) {
			a.require("definition:preview");
			conflict(stamp(a, h, f).equals(f.stamp()), "内容已变更，请重新试问");
			check(!current(a, h).terms().equals(f.terms()), "内容与生效词典一致");
			sample = evaluate(a, h, f, examples);
		}
		var entry = new Ticket(Store.id(), Long.toString(a.uid()), Instant.now(), f, sample, draft ? "草稿" : "待复核", null, null, null, null,
			draft ? null : examples);
		store.put(a.tenant(), draft ? DRAFT : PENDING, key, a.uid(), entry);
		if (!draft) {
			store.remove(a.tenant(), DRAFT, key);
		}
		return entry;
	}

	Object decide(Actor a, String id, Verdict v, HttpServletRequest request) {
		var h = resolve(a, id, true);
		var p = ticket(a, h, PENDING);
		conflict(v.version() == h.version() && p != null && p.id().equals(v.id()), "待审单或数据集已变化，请刷新");
		permit(!p.author().equals(Long.toString(a.uid())));
		check(v.approve() != null && v.reason() != null && v.reason().length() <= 160 && (v.approve() || !v.reason().isBlank()), "退回请填写原因，最多 160 字");
		var live = current(a, h);
		conflict(live.id().equals(p.form().base()), "生效词典已更新，请重新提交");
		access.confirm(request, a);
		if (v.approve()) {
			var examples = new ArrayList<Example>();
			conflict(evaluate(a, h, p.form(), examples).equals(p.sample()) && (p.examples() == null || p.examples().equals(examples)), "复核结果与提交时不一致");
			store.put(a.tenant(), LIVE, key(h), a.uid(), new Book(p.id(), live.version() + 1, p.form().terms()));
		}
		var result = new Ticket(p.id(), p.author(), p.time(), p.form(), p.sample(), v.approve() ? "已发布" : "已退回", v.reason(), Long.toString(a.uid()),
			Instant.now(), p.recovery(), p.examples());
		store.put(a.tenant(), HISTORY, key(h) + ":" + p.id(), a.uid(), result);
		store.remove(a.tenant(), PENDING, key(h));
		if (!v.approve()) {
			store.put(a.tenant(), DRAFT, key(h), Long.parseLong(p.author()), result);
		}
		return result;
	}

	// 只在原数据集的同一版快照上重放。历史问题失效时仍允许向前浏览。
	private Replay replay(Actor a, Head h, Form f) {
		try {
			var examples = new ArrayList<Example>();
			var answer = evaluate(a, h, f, examples);
			return new Replay(answer, null, examples);
		} catch (ResponseStatusException ex) {
			if (ex.getStatusCode().value() != 422) {
				throw ex;
			}
			return new Replay(null, ex.getReason(), null);
		}
	}

	Object restore(Actor a, String dataset, Restore request, HttpServletRequest r) {
		boolean submit = "submit".equals(request.action());
		check(submit || "compare".equals(request.action()), "请选择版本对比或恢复送审");
		var h = resolve(a, dataset, submit);
		permit(editor(a, h));
		var live = current(a, h);
		conflict(request.version() == h.version() && live.id().equals(request.base()), "生效词典或数据集已更新，请刷新");
		check(request.id() != null && !request.id().isBlank() && !request.id().equals(live.id()), "请选择历史发布版");
		var source = store.need(a.tenant(), HISTORY, key(h) + ":" + request.id(), Ticket.class);
		check("已发布".equals(source.state()) && source.form().version() == h.version() && source.id().equals(request.id()), "只能恢复当前数据集版本的历史发布单");
		var form = new Form(h.version(), live.id(), source.form().terms(), source.form().question(), "", "");
		var target = replay(a, h, form);
		var active = replay(a, h, new Form(h.version(), live.id(), live.terms(), form.question(), "", ""));
		var token = Store.hash(store.json.writeValueAsString(List.of(source.id(), stamp(a, h, form), active, target)));
		access.confirm(r, a);
		conflict(resolve(a, dataset, false).version() == h.version() && live.id().equals(current(a, h).id()), "词典已更新，请刷新");
		if (!submit) {
			return new Comparison(source.id(), source.form().base(), source.reviewed(), form.terms(), form.question(), active, target, token);
		}
		conflict(token.equals(request.stamp()), "版本对比已失效，请重新核对");
		conflict(ticket(a, h, PENDING) == null && ticket(a, h, DRAFT) == null, "有草稿或待审单，请先处理");
		check(target.answer() != null, "历史版本未通过重算，请检查术语和字段");
		check(!new HashSet<>(live.terms()).equals(new HashSet<>(form.terms())), "目标词典与生效版一致");
		check(valid(request.reason(), 160), "请填写 1 至 160 字恢复原因，首尾不留空白");
		var recovery = new Recovery(source.id(), source.reviewed(), request.reason(), active);
		var entry = new Ticket(Store.id(), Long.toString(a.uid()), Instant.now(), form, target.answer(), "待复核", null, null, null, recovery, target.examples());
		store.put(a.tenant(), PENDING, key(h), a.uid(), entry);
		return entry;
	}

	record Restore(String action, int version, String id, String base, String stamp, String reason) {
	}

	record Recovery(String source, Instant published, String reason, Replay active) {
	}

	record Replay(Datasets.Answer answer, String error, @JsonInclude(JsonInclude.Include.NON_NULL) List<Example> examples) {
	}

	record Comparison(String id, String prior, Instant published, List<Term> terms, String question, Replay active, Replay target, String stamp) {
	}

	record Example(String name, String question, String word, String measure, String op, String group, int rows, String total) {
	}

	record Guide(String owner,String question,String counterexample) {
        void checkLengths(){
            check(owner!=null&&owner.length()<=32&&question!=null&&question.length()<=120&&counterexample!=null&&counterexample.length()<=160,
                "负责人、示例问法和反例最多分别填写 32、120、160 字");
        }

        void complete(String name){
            check(List.of(owner,question,counterexample).stream().allMatch(v->valid(v,160)&&v.chars().noneMatch(Character::isISOControl)),
                "「"+name+"」请填写完整的负责人、示例问法和反例，去掉首尾空格与控制字符");
            check(!question.equals(counterexample),"「"+name+"」的示例问法与反例不能相同");
        }
    }

	record Term(String name,List<String> aliases,String domain,String objectName,String description,String field,Definitions.Condition condition,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY) List<Definitions.Condition> additional,
        @JsonInclude(JsonInclude.Include.NON_NULL) Guide guide){

        Term(String name,List<String> aliases,String domain,String objectName,String description,String field,Definitions.Condition condition,List<Definitions.Condition> additional){
            this(name,aliases,domain,objectName,description,field,condition,additional,null);
        }

        Term forQuery(){
            return guide==null?this:new Term(name,aliases,domain,objectName,description,field,condition,additional);
        }

        Term(String name,List<String> aliases,String domain,String objectName,String description,String field,Definitions.Condition condition){
            this(name,aliases,domain,objectName,description,field,condition,null);
        }

        Term {
            if(additional!=null && additional.isEmpty()){
                additional=null;
            }
        }

        List<Definitions.Condition> conditions(){
            var values=new ArrayList<Definitions.Condition>();
            if(condition!=null){
                values.add(condition);
            }
            if(additional!=null){
                values.addAll(additional);
            }
            return values;
        }

        List<String> words(){
            var result=new ArrayList<>(aliases);
            result.add(name);
            return result;
        }
    }

	record Book(String id, int version, List<Term> terms) {
		static final Book EMPTY = new Book("", 0, List.of());

        // 说明可能引用其他字段。查询命中、会话和看板中只保留参与计算的术语定义。
        Book forQuery(){
            return new Book(id,version,terms.stream().map(Term::forQuery).toList());
        }
	}

	record Form(int version, String base, List<Term> terms, String question, String stamp, String revision) {
	}

	record Ticket(String id, String author, Instant time, Form form, Datasets.Answer sample, String state, String reason, String reviewer, Instant reviewed,
		Recovery recovery, @JsonInclude(JsonInclude.Include.NON_NULL) List<Example> examples) {
	}

	record Verdict(String id, int version, Boolean approve, String reason) {
	}
}
