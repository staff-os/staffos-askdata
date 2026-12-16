
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import static io.staffos.askdata.Store.id;
import static io.staffos.askdata.Store.permit;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.Connections.Event;
import io.staffos.askdata.SourceController.Binding;
import io.staffos.askdata.SourceController.Info;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
class Definitions {
	static final List<String> DIMENSIONS = List.of("region", "channel", "month");
	final Store store;
	final Access access;

	final Vocabulary vocabulary;
	final DatasetIndicators indicators;
	final Datasets datasets;

	Definitions(Store store, Access access, Vocabulary vocabulary, DatasetIndicators indicators, Datasets datasets) {
		this.datasets = datasets;
		this.indicators = indicators;
		this.vocabulary = vocabulary;
		this.store = store;
		this.access = access;
	}

	private <T> T body(JsonNode input, Class<T> type) {
		try {
			T result = store.json.treeToValue(input, type);
			check(result != null, "请求不能为空");
			return result;
		} catch (tools.jackson.core.JacksonException e) {
			throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY, "请检查定义中的字段和类型");
		}
	}

	static void validate(Rule d) {
		check(d != null && d.key() != null && d.key().matches("[a-z][a-z0-9_]{0,31}") && !Access.METRICS.contains(d.key()), "请填写独立的指标编码");
		for (String s : new String[] { d.domain(), d.name(), d.description(), d.objectName(), d.left(), d.operation() }) {
			check(s != null && !s.isBlank() && s.equals(s.strip()) && s.length() <= 160 && !s.contains("【") && !s.contains("】"), "请填写业务域、对象、名称和口径");
		}
		check(d.domain().matches("[^/]{1,24}(/[^/]{1,24}){0,2}") && d.name().length() <= 32, "业务域最多三级，名称最多32字");
		check(d.aliases() != null && d.aliases().size() < 16
			&& d.aliases().stream().allMatch(s -> s != null && !s.isBlank() && s.length() <= 32 && !s.contains("【") && !s.contains("】")), "别名无效");
		check(java.util.Arrays.stream(d.domain().split("/")).allMatch(s -> s.equals(s.strip()) && !s.isBlank()), "业务域不能有空层或首尾空格");
		var words = new java.util.HashSet<>(d.aliases());
		check(words.size() == d.aliases().size() && words.add(d.name()) && !words.contains("销售额") && words.stream().allMatch(s -> s.equals(s.strip())),
			"名称与别名不能重复或包含首尾空格，销售额是保留的歧义词");
		check("cents".equals(d.field()), "销售金额必须绑定 cents，禁止发布孤立字段");
		check(List.of("alias", "reference", "add", "subtract", "ratio").contains(d.operation()), "不支持该公式");
		check(!d.key().equals(d.left()) && (d.unary() || d.right() != null && !d.right().isBlank() && !d.key().equals(d.right())), "禁止自引用或缺失操作数");
		if (d.dimensions() != null) {
			check(d.dimensions().stream().allMatch(x -> x != null && DIMENSIONS.contains(x))
				&& new java.util.HashSet<>(d.dimensions()).size() == d.dimensions().size(), "适用维度未知或重复");
		}
		if (d.condition() != null) {
			var f = d.condition();
			check(f.also() == null && f.value() != null
				&& ("region".equals(f.field()) && Access.REGIONS.contains(f.value()) || "channel".equals(f.field()) && List.of("线上", "线下").contains(f.value())),
				"只支持区域或渠道等值条件");
		}
		for (String s : new String[] { d.owner(), d.example(), d.counterexample() }) {
			check(s == null || s.length() <= 160, "责任人、示例和反例各限160字");
		}
	}

	static String field(Rule r) {
		return Store.hash(r.domain() + "\n" + r.objectName() + "\n" + r.field());
	}

	Set<String> disabled(long t) {
		return store.all(t, "disabledField", Field.class).stream().map(Field::key).collect(Collectors.toSet());
	}

	static boolean available(Version v, Set<String> off) {
		return !off.contains(field(v.rule())) && v.children().stream().allMatch(child -> available(child, off));
	}

	static boolean authorized(Actor a, Version v) {
		var d = v.rule();
		var f = d.condition();
		if (f != null && ("region".equals(f.field()) ? !a.policy().regions().contains(f.value()) : !a.policy().channel())) {
			return false;
		}
		return Access.includes(a.policy().domains(), d.domain()) && a.has("definition:read")
			&& d.inputs().stream().allMatch(k -> Access.METRICS.contains(k) ? a.policy().metrics().contains(k) : authorized(a, v.child(k)));
	}

	boolean visible(Actor a, Version v) {
		return authorized(a, v) && available(v, disabled(a.tenant()));
	}

	List<Version> active(Actor a) {
		var off = disabled(a.tenant());
		return store.all(a.tenant(), "activeRule", Version.class).stream().filter(v -> authorized(a, v) && available(v, off)).toList();
	}

	@GetMapping("/definitions")
	Object list(HttpServletRequest r, @RequestParam(defaultValue = "") String domain, @RequestParam(defaultValue = "") String q,
		@RequestParam(defaultValue = "false") boolean workspace, @RequestParam(defaultValue = "") String scope,
		@RequestParam(defaultValue = "") String dataset) {
		var a = access.actor(r, "definition:read");
		if (!dataset.isEmpty()) {
			var limited = datasets.restrictedDefinitions(a, dataset, scope, r);
			if (limited != null) {
				return limited;
			}
			if ("metrics".equals(scope)) {
				return indicators.workspace(a, dataset, r);
			}
			check(scope.isEmpty(), "不支持的定义范围");
			return vocabulary.workspace(a, dataset, r);
		}
		boolean editor = SourceController.fullScope(a) && (a.has("definition:edit") || a.has("definition:approve"));
		var items = active(a).stream().filter(v -> v.rule().matches(domain, q)).map(v -> editor ? v : v.summary()).toList();
		List<Version> versions = editor
			? store.all(a.tenant(), "rule", Version.class).stream()
				.filter(v -> authorized(a, v) && v.rule().matches(domain, q) && (v.author() == a.uid() || a.has("definition:approve"))).toList()
			: List.of();
		var off = disabled(a.tenant());
		var blocked = versions.stream().filter(v -> !available(v, off)).map(Version::id).toList();
		Map<String, Object> result = new HashMap<>();
		result.put("active", items);
		result.put("versions", versions);
		result.put("blocked", blocked);
		if (workspace) {
			result.put("manager", editor);
			if (editor) {
				result.put("drafts", store.all(a.tenant(), "termDraft", Draft.class).stream().filter(v -> v.author() == a.uid() && a.has("definition:edit"))
					.filter(v -> (domain.isBlank() || v.rule().domain() != null) && v.rule().matches(domain, q)).toList());
				result.put("metricDrafts",
					store.all(a.tenant(), "metricDraft", Draft.class).stream().filter(v -> v.author() == a.uid() && a.has("definition:edit")).toList());
				result.put("disabled", versions.stream().filter(v -> off.contains(field(v.rule()))).map(Version::id).toList());
				result.put("mine", versions.stream().filter(v -> v.author() == a.uid()).map(Version::id).toList());
			}
		}
		access.confirm(r, a);
		return result;
	}

	// 在同一租户的销售快照上串行变更，避免停用字段与审批交错。
	void lock(long t) {
		conflict(!store.db.queryForList("SELECT id FROM asset WHERE tenant=? AND kind='active' AND id='sales' FOR UPDATE", String.class, t).isEmpty(),
			"请先发布销售数据");
	}

	Origin origin(long t) {
		var source = store.need(t, "active", "sales", Info.class);
		var binding = store.get(t, "snapshotBinding", source.id(), Binding.class);
		boolean exact = binding != null;
		if (!exact) {
			binding = store.need(t, "binding", source.source(), Binding.class);
		}
		Map<String, String> columns = new java.util.TreeMap<>();
		for (String key : Connections.FIELDS) {
			columns.put(key, binding.mapping().getOrDefault(key, key));
		}
		return new Origin(source.source(), source.batch(), source.digest(), columns.get("cents"), source.id(), exact, columns);
	}

	static int size(Version v, String key) {
		check(!key.equals(v.rule().key()), "指标循环依赖");
		return 1 + v.children().stream().mapToInt(child -> size(child, key)).sum();
	}

	Version prepare(Actor a, Rule d, Version restore) {
		validate(d);
		long t = a.tenant();
		var nodes = new ArrayList<Version>();
		for (String input : d.inputs()) {
			if (!Access.METRICS.contains(input)) {
				var child = restore == null ? store.need(t, "activeRule", input, Version.class) : restore.child(input);
				check(d.unary() || "分".equals(child.unit()), "运算仅支持金额，不能混用百分比");
				nodes.add(child);
			}
		}
		check(nodes.stream().mapToInt(v -> size(v, d.key())).sum() < 16, "公式展开后最多16个指标");
		var prev = store.get(t, "activeRule", d.key(), Version.class);
		var next = new Version(id(), d, a.uid(), prev == null ? 1 : prev.version() + 1, "待复核", nodes, origin(t), Instant.now(), null, null,
			restore == null ? null : restore.id());
		check(d.dimensions() == null || next.axes().containsAll(d.dimensions()), "超出引用口径的共有维度");
		conflict(available(next, disabled(t)), "字段已停用，请检查绑定和引用指标");
		return next;
	}

	@PostMapping("/definitions/preview")
	Object preview(@RequestBody JsonNode input, @RequestParam(defaultValue = "") String scope, @RequestParam(defaultValue = "") String dataset,
		HttpServletRequest r, @RequestParam(defaultValue = "") String group) {
		var a = access.actor(r, "definition:preview");
		if (!dataset.isEmpty()) {
			if ("metrics".equals(scope)) {
				return indicators.preview(a, dataset, body(input, DatasetIndicators.Form.class), r);
			}
			if ("transfer".equals(scope)) {
				return vocabulary.transfer(a, dataset, body(input, VocabularyTransfer.Request.class), r);
			}
			if ("import".equals(scope)) {
				return vocabulary.inspect(a, dataset, body(input, VocabularyImport.Request.class), r);
			}
			check(scope.isEmpty(), "不支持的定义范围");
			return vocabulary.preview(a, dataset, body(input, Vocabulary.Form.class), r);
		}
		Rule d = body(input, Rule.class);
		a.require("query:run");
		SourceController.manage(a);
		var v = prepare(a, d, null);
		var info = store.need(a.tenant(), "active", "sales", Info.class);
		conflict(info.digest().equals(v.origin().digest()), "批次已变化，请重新预览");
		var snapshot = store.need(a.tenant(), "snapshot", info.id(), Connections.Snapshot.class);
		String by = group.isEmpty() ? v.axes().stream().findFirst().orElse("total") : group;
		check("total".equals(by) || v.axes().contains(by), "该口径不支持所选维度");
		var data = Sales.compute(snapshot, a, new Sales.Plan(d.key(), by, null, null), v);
		data.put("components", Sales.components(snapshot, v));
		data.put("dimensions", v.axes());
		data.put("origin", v.origin());
		data.put("conflicts",
			active(a).stream().map(Version::rule)
				.filter(rule -> !rule.key().equals(d.key()) && (rule.name().equals(d.name()) || rule.aliases().contains(d.name())
					|| d.aliases().contains(rule.name()) || d.aliases().stream().anyMatch(rule.aliases()::contains)))
				.map(rule -> rule.domain() + " · " + rule.name()).toList());
		var previous = store.get(a.tenant(), "activeRule", d.key(), Version.class);
		data.put("previous", previous);
		data.put("stamp", stamp(v, previous));
		access.confirm(r, a);
		return data;
	}

	@PostMapping("/definitions/field")
	@Transactional
	List<String> fieldState(@RequestBody Toggle input, HttpServletRequest r) {
		var a = access.actor(r, "definition:field");
		SourceController.manage(a);
		long t = a.tenant();
		lock(t);
		var d = store.need(t, "rule", input.id(), Version.class).rule();
		var key = field(d);
		check(input.enabled() != null, "必须指定字段状态");
		var affected = store.all(t, "rule", Version.class).stream().filter(v -> !available(v, Set.of(key))).map(v -> v.rule().key()).distinct().sorted()
			.toList();
		if (input.enabled()) {
			store.remove(t, "disabledField", key);
		} else {
			store.put(t, "disabledField", key, a.uid(), new Field(key, d.domain(), d.objectName(), Instant.now()));
		}
		store.put(t, "fieldLog", id(), a.uid(), Map.of("field", key, "enabled", input.enabled(), "affected", affected));
		return affected;
	}

	// 同时锁定预览的输入、数据快照和依赖版本，避免并发发布后沿用旧试算。
	String stamp(Version v, Version previous) {
		return Store.hash(store.json
			.writeValueAsString(List.of(v.rule(), v.origin(), v.children().stream().map(Version::id).toList(), previous == null ? "" : previous.id())));
	}

	@PostMapping("/definitions")
	@Transactional
	Object create(@RequestBody JsonNode input, @RequestParam(defaultValue = "") String scope, @RequestParam(defaultValue = "") String dataset,
		HttpServletRequest r, @RequestParam(defaultValue = "submit") String action, @RequestParam(defaultValue = "") String stamp) {
		var a = access.actor(r, "definition:edit");
		if (!dataset.isEmpty()) {
			if ("metrics".equals(scope)) {
				return indicators.change(a, dataset, body(input, DatasetIndicators.Form.class), action, r);
			}
			check(scope.isEmpty(), "不支持的定义范围");
			return vocabulary.change(a, dataset, body(input, Vocabulary.Form.class), action, r);
		}
		Rule d = body(input, Rule.class);
		SourceController.manage(a);
		lock(a.tenant());
		check(d.key() != null && d.key().matches("[a-z][a-z0-9_]{0,31}") && !Access.METRICS.contains(d.key()), "编码应以小写字母开头，最多 32 位");
		String draftKey = Store.hash(a.uid() + "#" + d.key());
		boolean metric = List.of("metric", "metricDraft", "discardMetric").contains(action);
		String kind = metric ? "metricDraft" : "termDraft";
		if ("discard".equals(action) || "discardMetric".equals(action)) {
			store.remove(a.tenant(), kind, draftKey);
			return Map.of("removed", true);
		}
		if ("draft".equals(action) || "metricDraft".equals(action)) {
			check((metric ? List.of("add", "subtract", "ratio", "reference").contains(java.util.Objects.toString(d.operation(), ""))
				: "alias".equals(d.operation())) && d.aliases() != null && d.aliases().stream().allMatch(s -> s != null) && d.name() != null
				&& !d.name().isBlank() && d.name().length() <= 32 && store.json.writeValueAsString(d).length() <= 4096, "请填写术语名称，草稿长度不能超过 4096 字");
			var draft = new Draft(d, a.uid(), Instant.now());
			store.put(a.tenant(), kind, draftKey, a.uid(), draft);
			return draft;
		}
		check(metric || "term".equals(action) || "submit".equals(action), "不支持的保存方式");
		var next = prepare(a, d, null);
		if (metric || "term".equals(action)) {
			a.require("definition:preview");
			a.require("query:run");
			check(metric != "alias".equals(d.operation()), "术语与指标不可互换");
			check(d.owner() != null && !d.owner().isBlank()
				&& (metric || java.util.stream.Stream.of(d.example(), d.counterexample()).allMatch(s -> s != null && !s.isBlank())), "请补齐责任人或术语正反例");
			var prev = store.get(a.tenant(), "activeRule", d.key(), Version.class);
			conflict(prev == null || metric != "alias".equals(prev.rule().operation()), "编码已被其他类型的口径使用");
			conflict(stamp(next, prev).equals(stamp), "试算结果已失效，请重新试算");
			store.remove(a.tenant(), kind, draftKey);
		}
		store.put(a.tenant(), "rule", next.id(), a.uid(), next);
		return next;
	}

	@PostMapping("/definitions/restore")
	@Transactional
	Object restore(@RequestBody JsonNode value, @RequestParam(defaultValue = "") String dataset, HttpServletRequest r) {
		var a = access.actor(r, "definition:restore");
		a.require("definition:edit");
		SourceController.manage(a);
		if (!dataset.isEmpty()) {
			a.require("definition:preview");
			return vocabulary.restore(a, dataset, body(value, Vocabulary.Restore.class), r);
		}
		var input = body(value, Ref.class);
		lock(a.tenant());
		var prior = store.need(a.tenant(), "rule", input.id(), Version.class);
		conflict("已发布".equals(prior.state()), "只能恢复已发布版本");
		var next = prepare(a, prior.rule(), prior);
		store.put(a.tenant(), "rule", next.id(), a.uid(), next);
		return next;
	}

	@PostMapping("/definitions/review")
	@Transactional
	Object review(@RequestBody JsonNode input, @RequestParam(defaultValue = "") String scope, @RequestParam(defaultValue = "") String dataset,
		HttpServletRequest r) {
		var a = access.actor(r, "definition:approve");
		if (!dataset.isEmpty()) {
			if ("metrics".equals(scope)) {
				return indicators.decide(a, dataset, body(input, DatasetIndicators.Decision.class), r);
			}
			check(scope.isEmpty(), "不支持的定义范围");
			return vocabulary.decide(a, dataset, body(input, Vocabulary.Verdict.class), r);
		}
		Review review = body(input, Review.class);
		SourceController.manage(a);
		long t = a.tenant();
		lock(t);
		var old = store.need(t, "rule", review.id(), Version.class);
		permit(old.author() != a.uid());
		conflict("待复核".equals(old.state()), "已完成复核");
		check(review.approve() != null, "请选择复核结果");
		var d = old.rule();
		validate(d);
		var next = new Version(old.id(), d, old.author(), old.version(), review.approve() ? "已发布" : "已退回", old.children(), old.origin(), old.submitted(),
			Long.toString(a.uid()), Instant.now(), old.restoredFrom());
		if (review.approve()) {
			conflict(available(old, disabled(t)), "字段已停用");
			conflict(old.origin().current(origin(t)), "来源已变化，请重新提交");
			var prior = store.get(t, "activeRule", d.key(), Version.class);
			conflict(old.version() == (prior == null ? 1 : prior.version() + 1), "已有更新版本，请重新提交");
			store.put(t, "activeRule", d.key(), a.uid(), next);
		}
		store.put(t, "rule", next.id(), old.author(), next);
		return next;
	}

	record Rule(String key, String domain, String name, List<String> aliases, String objectName, String field, String description, String left,
		String operation, String right, Condition condition, String owner, String example, String counterexample,List<String> dimensions) {
        Rule(String key, String domain, String name, List<String> aliases, String objectName, String field, String description, String left,
             String operation, String right, Condition condition, String owner, String example, String counterexample) {
            this(key, domain, name, aliases, objectName, field, description, left, operation, right, condition, owner, example, counterexample, null);
        }

        boolean unary() {
            return "alias".equals(operation) || "reference".equals(operation);
        }

		List<String> inputs() {
			return unary() || left.equals(right) ? List.of(left) : List.of(left, right);
		}

		boolean matches(String scope, String q) {
			return (scope.isBlank() || domain.equals(scope) || domain.startsWith(scope + "/"))
				&& (name.contains(q) || key.contains(q) || aliases.stream().anyMatch(x -> x.contains(q)));
		}

		boolean mentioned(String text) {
			return text.contains(name) || aliases.stream().anyMatch(text::contains);
		}
	}

	record Version(String id, Rule rule, long author, int version, String state, List<Version> dependencies, Origin origin, Instant submitted,
		String reviewer, Instant reviewed, String restoredFrom) {
		List<Version> children() {
			return dependencies == null ? List.of() : dependencies;
		}

		Version child(String key) {
			return children().stream().filter(v -> v.rule().key().equals(key)).findFirst().orElseThrow();
		}

		List<String> axes() {
            var result = new ArrayList<>(DIMENSIONS);
            if (rule.dimensions() != null) {
                result.retainAll(rule.dimensions());
            }
            for (Version v : children()) {
                result.retainAll(v.axes());
            }
            return result;
        }

		String unit() {
			if (rule.unary() && !children().isEmpty()) {
				return child(rule.left()).unit();
			}
			return "ratio".equals(rule.operation()) ? "%" : "分";
		}

		Object summary() {
			return Map.of("id", id, "version", version, "rule", rule, "state", state, "unit", unit(), "dimensions", axes());
		}
	}

	record Origin(String source, String batch, String digest, String column, String snapshot, Boolean exact, Map<String, String> columns) {
		// 早期批次只有来源、批号、摘要和金额列，缺少标记时不能宣称精确映射。
		Origin {
			exact = Boolean.TRUE.equals(exact);
		}

        boolean current(Origin active) {
            return snapshot == null ? source.equals(active.source()) && batch.equals(active.batch()) && digest.equals(active.digest()) && column.equals(active.column()) : equals(active);
        }
	}

	record Draft(Rule rule, long author, Instant saved) {
	}

	record Condition(String field, String value, @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY) List<String> also) {
        Condition(String field,String value){
            this(field,value,null);
        }

        Condition {
            if(also!=null && also.isEmpty()){
                also=null;
            }
        }

        List<String> values(){
            return also==null?List.of(value):java.util.stream.Stream.concat(java.util.stream.Stream.of(value),also.stream()).toList();
        }

        boolean includes(String candidate){
            return candidate!=null && (value.equals(candidate)||also!=null && also.contains(candidate));
        }

		boolean matches(Event e) {
			return value.equals("region".equals(field) ? e.region() : e.channel());
		}
	}

	record Field(String key, String domain, String objectName, Instant time) {
	}

	record Review(String id, Boolean approve) {
	}

	record Toggle(String id, Boolean enabled) {
	}

	record Ref(String id) {
	}
}
