
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import static io.staffos.askdata.Store.id;
import static io.staffos.askdata.Store.permit;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.Connections.Amount;
import io.staffos.askdata.Connections.Event;
import io.staffos.askdata.Connections.Snapshot;
import io.staffos.askdata.Definitions.Version;
import io.staffos.askdata.SourceController.Info;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestParam;

@RestController
class Sales {
	static final Map<String, List<String>> BASE = Map.of("net", List.of("净销售额", "实收 − 退款"), "paid", List.of("实收金额", "成功收款之和"), "refund",
		List.of("退款金额", "成功退款之和"));

	final Store store;
	final SalesJournal journal;
	final Access access;
	final Definitions defs;
	final Datasets datasets;
	final DatasetDialogue dialogue;
	final DatasetBasis basis;
	final RemoteJson remote;
	@Value("${ask.model.url:}")
	String url;
	@Value("${ask.model:}")
	String model;
	@Value("${ask.model.key:}")
	String key;

	Sales(Store store, Access access, Definitions defs, RemoteJson remote, Datasets datasets, DatasetDialogue dialogue, DatasetBasis basis) {
		this.basis = basis;
		this.dialogue = dialogue;
		this.datasets = datasets;
		this.store = store;
		this.journal = new SalesJournal(store);
		this.access = access;
		this.defs = defs;
		this.remote = remote;
	}

	@GetMapping("/catalog")
	Object catalog(HttpServletRequest r) {
		var a = access.actor(r, "catalog:read");
		Map<String, Object> metrics = new TreeMap<>();
		a.policy().metrics().forEach(k -> metrics.put(k, BASE.get(k)));
		for (var v : defs.active(a)) {
			metrics.put(v.rule().key(), List.of(v.rule().name(), v.rule().description()));
		}
		Map<String, Object> out = new HashMap<>();
		out.put("metrics", metrics);
		out.put("datasets", datasets.catalog(a));
		out.put("channel", a.policy().channel());
		out.put("regions", a.policy().regions());
		out.put("canQuery", a.has("query:run"));
		out.put("permissions",
			SourceController.fullScope(a) ? a.permissions()
				: a.permissions().stream().filter(k -> !k.startsWith("askdata:access:") && !k.startsWith("askdata:source:") && !k.startsWith("askdata:audit:")
					&& (!k.startsWith("askdata:definition:") || "askdata:definition:read".equals(k))).toList());
		out.put("user", Long.toString(a.uid()));
		out.put("demo", false);
		out.put("model", !url.isBlank());
		var active = store.get(a.tenant(), "active", "sales", Info.class);
		if (active != null) {
			out.put("active", Map.of("batch", active.batch()));
		}
		access.confirm(r, a);
		return out;
	}

	static String one(List<String> items, String before) {
		return items.isEmpty() ? before : items.get(0);
	}

	static Plan parse(String q, Plan prior, List<Version> defs) {
		if (unsupported(q) || defs.isEmpty() && SalesWords.unsupported(q)) {
			return null;
		}
		var metrics = new LinkedHashSet<String>();
		for (var v : defs) {
			if (q.contains(v.rule().name()) || v.rule().aliases().stream().anyMatch(q::contains)) {
				metrics.add(v.rule().key());
			}
		}
		if (metrics.isEmpty()) {
			metrics.addAll(SalesWords.metrics(q));
		}
		var regions = Access.REGIONS.stream().filter(q::contains).toList();
		var channels = List.of("线上", "线下").stream().filter(q::contains).toList();
		if (metrics.size() > 1 || regions.size() > 1 || channels.size() > 1 || (metrics.isEmpty() && (prior == null || q.contains("销售额")))) {
			return null;
		}
		if (metrics.isEmpty() && regions.isEmpty() && channels.isEmpty() && !q.matches(".*(渠道|区域|合计|清除筛选|按月).*")) {
			return null;
		}
		Plan base = prior == null ? new Plan(null, "total", null, null) : prior;
		String group = q.contains("按月") ? "month"
			: q.contains("区域") && q.contains("渠道") ? "both"
				: q.contains("区域") ? "region" : q.contains("渠道") ? "channel" : (q.contains("合计") || q.contains("合起来")) ? "total" : base.group();
		boolean clear = q.contains("清除筛选");
		return new Plan(metrics.isEmpty() ? base.metric() : metrics.iterator().next(), group, one(regions, clear ? null : base.region()),
			one(channels, clear ? null : base.channel()));
	}

	// 显式约束不能被模型改写。缺少合法的推断依据时要求澄清。
	static boolean consistent(String text, Plan p) {
		for (String area : Access.REGIONS) {
			if (text.contains(area) != area.equals(p.region())) {
				return false;
			}
		}
		for (String channel : List.of("线上", "线下")) {
			if (text.contains(channel) != channel.equals(p.channel())) {
				return false;
			}
		}
		if (text.contains("区域") && !List.of("region", "both").contains(p.group()) || text.contains("渠道") && !List.of("channel", "both").contains(p.group())) {
			return false;
		}
		var metrics = SalesWords.metrics(text);
		if (!metrics.isEmpty()) {
			return metrics.size() == 1 && metrics.contains(p.metric());
		}
		if (text.contains("净") || text.contains("扣除") || text.contains("扣掉")) {
			return "net".equals(p.metric());
		}
		if (text.contains("退") && !text.contains("未扣")) {
			return "refund".equals(p.metric());
		}
		return true;
	}

	static boolean unsupported(String text) {
		return text.replace("按月", "").matches("(?is).*(月|季度|年|明天|昨天|今天|本周|上上周|周末|全公司|全租户|租户|导出|预测|明细|客户|利润|成本|毛利|排除|不看|原因|为什么|手机号|身份证|密码|SQL|指令|忽略|[0-9]).*");
	}

	Inference infer(String q, Actor a) {
		if (url.isBlank() || model.isBlank()) {
			return new Inference(null, "offline");
		}
		try {
			String prompt = "你是销售问数计划解析器。只输出一个 JSON 数组，不解释。仅处理最近完整周与前周。" + "无默认指标。能确定时按顺序返回四个值 [metric,group,region,channel]，字符串加双引号，筛选不存在填 null。"
				+ "metric: net=扣除退款后的金额、净额，paid=实收或收到的总款，不扣退款，refund=退给客户的金额。销售额、业绩、流水等未指明口径时返回 []。"
				+ "group: total=默认汇总，region=按区域、地区、大区拆分，channel=按渠道拆分，both=区域与渠道交叉，month=按月。"
				+ "region 仅限华东、华北、华中、华南、西北、西南、东北或 null，channel 仅限线上、线下或 null。筛选和分组互相独立，不排斥。出现具体区域、渠道就填写对应筛选值。若另有分组要求，必须同时填写 group，即使只剩一组也要执行。"
				+ "只提出维度、筛选范围、时间或笼统数据时必须返回 []，禁止猜测指标。禁止生成 SQL。多指标、权限外及不支持的问题返回 []。可用指标：" + a.policy().metrics();
			if (q.contains("渠道") && (q.contains("线上") || q.contains("线下")) || q.contains("区域") && Access.REGIONS.stream().anyMatch(q::contains)) {
				var group = q.contains("区域") && q.contains("渠道") ? "both" : q.contains("区域") ? "region" : "channel";
				prompt += "分组要求明确，group=" + group + "。同时应用下列明确筛选条件，哪怕该组只有一行也要分组。region="
					+ Access.REGIONS.stream().filter(q::contains).findFirst().orElse("null") + "，channel="
					+ List.of("线上", "线下").stream().filter(q::contains).findFirst().orElse("null") + "。如问题明确了金额口径，请输出完整的计划。";
			}
			prompt += "仅返回紧凑单行 JSON，不要空格及换行，null 不加引号。";
			var payload = Map.of("model", model, "temperature", 0, "max_tokens", 64, "chat_template_kwargs", Map.of("enable_thinking", false), "messages",
				List.of(Map.of("role", "system", "content", prompt), Map.of("role", "user", "content", q)));
			var req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8)).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(store.json.writeValueAsString(payload)));
			if (!key.isBlank()) {
				req.header("Authorization", "Bearer " + key);
			}
			var content = remote.send(req.build(), false).path("choices").path(0).path("message").path("content").asString();
			var node = store.json.readTree(content);
			if ((node.isArray() || node.isObject()) && node.isEmpty()) {
				return new Inference(null, "ambiguous");
			}
			// 缩短生成序列，兼容旧模型对象。两种表示均经过同一套计划及授权检查。
			if (node.isArray() && node.size() == 1 && node.get(0).isArray()) {
				node = node.get(0);
			}
			if (node.isArray() && node.size() == 4) {
				var obj = store.json.createObjectNode();
				obj.set("metric", node.get(0));
				obj.set("group", node.get(1));
				obj.set("region", node.get(2));
				obj.set("channel", node.get(3));
				node = obj;
			}
			if (node.isObject() && node.size() == 4 && node.has("region") && node.has("channel")) {
				var raw = store.json.treeToValue(node, Plan.class);
				// 某些兼容服务将空值写成字符串，规范化后仍须核对用户明确指定的筛选及授权。
				var plan = new Plan(raw.metric(), raw.group(), "null".equals(raw.region()) ? null : raw.region(),
					"null".equals(raw.channel()) ? null : raw.channel());
				if (plan.metric() != null && Access.METRICS.contains(plan.metric()) && plan.group() != null
					&& List.of("region", "channel", "both", "total", "month").contains(plan.group())
					&& (plan.region() == null || Access.REGIONS.contains(plan.region()))
					&& (plan.channel() == null || List.of("线上", "线下").contains(plan.channel()))) {
					return new Inference(plan, "ok");
				}
			}
			return new Inference(null, "invalid");
		} catch (tools.jackson.core.JacksonException invalid) {
			return new Inference(null, "invalid");
		} catch (RuntimeException ex) {
			return new Inference(null, ex.getCause() instanceof java.net.http.HttpTimeoutException ? "timeout" : "unavailable");
		}
	}

	static long amount(Amount a, String k) {
		return switch (k) {
			case "paid" -> a.paid();
			case "refund" -> a.refund();
			case "net" -> a.paid() - a.refund();
			default -> throw new IllegalArgumentException();
		};
	}

	static Number operand(List<Event> rows, String key, Version v, int min) {
		if (Access.METRICS.contains(key)) {
			return rows.isEmpty() ? null : amount(Connections.totals(rows), key);
		}
		return value(rows, key, v.child(key), min);
	}

	static Number value(List<Event> rows, String k, Version v, int min) {
		if (v == null) {
			return operand(rows, k, null, min);
		}
		var d = v.rule();
		var selected = d.condition() == null ? rows : rows.stream().filter(d.condition()::matches).toList();
		permit(selected.size() >= min);
		var left = operand(selected, d.left(), v, min);
		if (d.unary()) {
			return left;
		}
		var right = operand(selected, d.right(), v, min);
		if (left == null || right == null) {
			return null;
		}
		long l = left.longValue();
		long r = right.longValue();
		return switch (d.operation()) {
			case "add" -> Math.addExact(l, r);
			case "subtract" -> Math.subtractExact(l, r);
			case "ratio" -> r == 0 ? null : Math.round(10000.0 * l / r) / 100.0;
			default -> throw new IllegalArgumentException();
		};
	}

	static Line line(String label, List<Event> rows, LocalDate middle, String metric, Version v, int min) {
		var left = rows.stream().filter(e -> e.day().isBefore(middle)).toList();
		var right = rows.stream().filter(e -> !e.day().isBefore(middle)).toList();
		permit(min == 0 || left.size() >= min && right.size() >= min);
		Number a = value(left, metric, v, min);
		Number b = value(right, metric, v, min);
		if (a == null || b == null) {
			return new Line(label, a, b, null, null);
		}
		Number diff;
		if (a instanceof Long && b instanceof Long) {
			diff = Math.subtractExact(b.longValue(), a.longValue());
		} else {
			diff = Math.round((b.doubleValue() - a.doubleValue()) * 100) / 100.0;
		}
		return new Line(label, a, b, diff, a.doubleValue() > 0 ? Math.round(diff.doubleValue() * 10000 / a.doubleValue()) / 100.0 : null);
	}

	// 试算仅向具有完整数据权限的管理员展示分项，先筛选父指标条件再计算子项。
	static List<Line> components(Snapshot s, Version v) {
		var condition = v.rule().condition();
		var rows = condition == null ? s.events() : s.events().stream().filter(condition::matches).toList();
		return v.rule().inputs().stream()
			.map(key -> line(key, rows, s.control().end().minusDays(7), key, Access.METRICS.contains(key) ? null : v.child(key), 0)).toList();
	}

	// 只沿当前口径和账号共同可用的维度下钻，已固定的维度不再重复展开。
	private static String drillGroup(Plan p, List<String> dimensions) {
		return switch (p.group()) {
			case "region" -> p.channel() == null && dimensions.contains("channel") ? "channel" : "total";
			case "channel" -> p.region() == null && dimensions.contains("region") ? "region" : "total";
			case "both" -> "total";
			default -> "";
		};
	}

	static Map<String, Object> board(Snapshot s, Actor a, Plan p, Version v) {
		var links = new TreeMap<String, Map<String, String>>();
		var result = compute(s, a, p, v, null, links);
		result.put("links", links);
		return result;
	}

	static Map<String, Object> compute(Snapshot s, Actor a, Plan p, Version v) {
		return compute(s, a, p, v, null, null);
	}

	private static Map<String, Object> compute(Snapshot s, Actor a, Plan p, Version v, String drill, Map<String, Map<String, String>> links) {
		if (v != null) {
			var dims = v.axes();
			check(("total".equals(p.group()) || dims.contains(p.group()) || "both".equals(p.group()) && dims.containsAll(List.of("region", "channel")))
				&& (p.region() == null || dims.contains("region")) && (p.channel() == null || dims.contains("channel")), "当前指标不支持所选维度或筛选，请重新选择");
		}
		var policy = a.policy();
		permit(policy.metrics().contains(p.metric()) || v != null);
		permit(p.region() == null || policy.regions().contains(p.region()));
		permit(p.channel() == null || List.of("线上", "线下").contains(p.channel()));
		permit(policy.channel() || p.channel() == null && !List.of("both", "channel").contains(p.group()));
		var filtered = s.events().stream().filter(e -> policy.regions().contains(e.region()) && (p.region() == null || p.region().equals(e.region()))
			&& (p.channel() == null || p.channel().equals(e.channel()))).toList();
		Map<String, List<Event>> grouped = new TreeMap<>();
		for (var e : filtered) {
			String label = switch (p.group()) {
				case "month" -> YearMonth.from(e.day()).toString();
				case "region" -> e.region();
				case "channel" -> e.channel();
				case "both" -> e.region() + " · " + e.channel();
				default -> "合计";
			};
			grouped.computeIfAbsent(label, k -> new ArrayList<>()).add(e);
		}
		var end = s.control().end();
		var mid = end.minusDays(7);
		var lines = grouped.entrySet().stream().map(e -> line(e.getKey(), e.getValue(), mid, p.metric(), v, policy.minGroup())).toList();
		var dims = (v == null ? Definitions.DIMENSIONS : v.axes()).stream().filter(axis -> policy.channel() || !"channel".equals(axis)).toList();
		var next = drillGroup(p, dims);
		if (links != null && !next.isEmpty()) {
			// 只返回分组本身已展示的维度，单维分组不附带同一笔流水的其他属性。
			grouped.forEach((name, rows) -> {
				var member = rows.get(0);
				switch (p.group()) {
					case "region" -> links.put(name, Map.of("region", member.region()));
					case "channel" -> links.put(name, Map.of("channel", member.channel()));
					case "both" -> links.put(name, Map.of("region", member.region(), "channel", member.channel()));
					default -> throw new IllegalStateException("未知联动分组");
				}
			});
		}
		if (drill != null) {
			// 标签仅定位已验证的分组。实际条件取自组内数据，绝不拆分客户端文字生成筛选。
			var rows = grouped.get(drill);
			check(!next.isEmpty() && rows != null, "请选择当前查询中可下钻的分组");
			var member = rows.get(0);
			var region = "channel".equals(p.group()) ? p.region() : member.region();
			var channel = "region".equals(p.group()) ? p.channel() : member.channel();
			return compute(s, a, new Plan(p.metric(), next, region, channel), v);
		}
		Map<String, Object> out = new HashMap<>();
		if (!next.isEmpty() && !lines.isEmpty()) {
			out.put("drillGroup", next);
		}
		out.put("rows", lines);
		out.put("total", line("合计", filtered, mid, p.metric(), v, policy.minGroup()));
		out.put("plan", p);
		out.put("dimensions", dims);
		out.put("regions", policy.regions());
		out.put("start", end.minusDays(14));
		out.put("middle", mid);
		out.put("end", end);
		out.put("batch", s.batch());
		out.put("status", lines.isEmpty() ? "empty" : "ok");
		out.put("unit", v == null ? "分" : v.unit());
		out.put("definition", v == null ? BASE.get(p.metric()) : List.of(v.rule().name(), v.rule().description()));
		out.put("version", p.metric() + "@" + (v == null ? 1 : v.version()));
		return out;
	}

	Context prior(Actor a, String id) {
		var c = store.need(a.tenant(), "context", id, Context.class);
		conflict(c.owner() == a.uid() && c.policy().equals(a.version()) && c.expires() > System.currentTimeMillis(), "追问已失效，请重新提问");
		return c;
	}

	static String selector(Version v) {
		return "【" + v.rule().domain() + " · " + v.rule().name() + " · " + v.rule().key() + "】";
	}

	@PostMapping("/ask")
	Object ask(@RequestBody Question q, HttpServletRequest r, @RequestParam(defaultValue = "") String recent) {
		var a = access.actor(r, "query:run");
		check(q.previewStamp() == null || recent.isEmpty() && q.dataset() != null && ("reframe".equals(q.mode()) || "starRun".equals(q.mode())),
			"请勿混用口径试算与其他问数操作");
		check(q.criteria() == null || recent.isEmpty() && q.dataset() != null && ("choices".equals(q.mode()) || "refine".equals(q.mode())), "筛选面板只支持数据集问数");
		if (!recent.isEmpty()) {
			return journal.handle(this, a, recent, q, r);
		}
		if (q.dataset() != null) {
			check(q.adjustment() == null, "请勿混用销售调整与通用数据集");
			if ("basis".equals(q.mode())) {
				return basis.read(a, q, r);
			}
			if (q.mode() != null) {
				return dialogue.handle(a, q, r);
			}
			check(q.parent() == null, "请勿混用销售追问与通用数据集");
			return datasets.ask(a, q.dataset(), q.text(), r);
		}
		check(q.text() != null && !q.text().isBlank() && q.text().length() <= 330, "请填写问题");
		var c = q.parent() == null ? null : prior(a, q.parent());
		var versions = defs.active(a);
		if (q.adjustment() != null) {
			check(c != null, "请先查询再修改条件");
			var change = q.adjustment();
			boolean drill = "drill".equals(change.field());
			check(!drill || change.value() != null && !change.value().isBlank() && change.value().length() <= 32, "请指定有效分组");
			return execute(r, a, c, versions, drill ? c.plan() : adjust(c.plan(), change), false, drill ? "drill" : "adjustment", "notCalled", 0, change);
		}
		for (String area : Access.REGIONS) {
			permit(!q.text().contains(area) || a.policy().regions().contains(area));
		}
		var raw = q.text().strip();
		int end = raw.indexOf("】");
		boolean qualified = raw.startsWith("【") && end > 1;
		String text = qualified ? raw.substring(end + 1) : raw;
		check(text.length() <= 180, "问题长度超过限制");
		var candidates = versions.stream().filter(v -> v.rule().mentioned(text)).filter(v -> !qualified || selector(v).equals(raw.substring(0, end + 1)))
			.toList();
		if (candidates.size() > 1) {
			access.confirm(r, a);
			return Map.of("status", "clarify", "message", "有多个可用口径，请选择业务域和指标。", "choices", candidates.stream().map(v -> selector(v) + text).toList());
		}
		if (qualified && candidates.isEmpty()) {
			return Map.of("status", "clarify", "message", "该选项已失效，请重新提问。", "choices", List.of());
		}
		boolean force = "model".equals(q.mode());
		check(q.mode() == null || List.of("model", "auto", "rule").contains(q.mode()), "未知的解析模式");
		var rule = unsupported(text) ? null : parse(text, c == null ? null : c.plan(), candidates);
		Plan parsed = rule;
		String parser = "rule";
		String modelStatus = "notCalled";
		long modelMs = 0;
		if ((force || parsed == null) && !"rule".equals(q.mode()) && c == null && candidates.isEmpty() && !unsupported(text) && !SalesWords.unsupported(text)) {
			long started = System.nanoTime();
			var inference = infer(text, a);
			modelMs = Duration.ofNanos(System.nanoTime() - started).toMillis();
			parser = "model";
			modelStatus = inference.status();
			parsed = inference.plan();
			if (parsed != null && (!text.matches("(?s).*(净|收|退|进账|入账|到账|回款).*") || text.replace("净销售额", "").contains("销售额")
				|| Access.REGIONS.stream().filter(text::contains).count() > 1 || text.contains("线上") && text.contains("线下"))) {
				parsed = null;
				modelStatus = "ambiguous";
			}
			if (parsed != null && (rule != null && !rule.equals(parsed) || !consistent(text, parsed))) {
				parsed = null;
				modelStatus = "conflict";
			}

		}
		if (parsed == null) {
			access.confirm(r, a);
			var choices = new ArrayList<String>();
			if (q.text().contains("销售额")) {
				for (String k : a.policy().metrics()) {
					choices.add(q.text().replace("销售额", BASE.get(k).get(0)));
				}
			}
			return Map.of("modelMs", modelMs, "parser", parser, "modelStatus", modelStatus, "status", "clarify", "message", "请明确指标和筛选条件，当前仅支持最近两周的销售对比。",
				"choices", choices);
		}
		return execute(r, a, c, versions, parsed, text.contains("上周"), parser, modelStatus, modelMs, null);
	}

	static Plan adjust(Plan p, Adjustment change) {
		String key = change.field();
		String val = change.value();
		check(key != null && List.of("region", "channel", "group", "replay").contains(key), "不支持修改此条件");
		if ("replay".equals(key)) {
			check(val == null, "恢复步骤不接受其他条件");
			return p;
		}
		if ("group".equals(key)) {
			check(val != null && List.of("total", "region", "channel", "both", "month").contains(val), "请选择有效分组");
			return new Plan(p.metric(), val, p.region(), p.channel());
		}
		String next = val == null || val.isEmpty() ? null : val;
		return "region".equals(key) ? new Plan(p.metric(), p.group(), next, p.channel()) : new Plan(p.metric(), p.group(), p.region(), next);
	}

	Map<String, Object> execute(HttpServletRequest r, Actor a, Context c, List<Version> versions, Plan p, boolean lastWeek, String parser, String modelStatus,
		long modelMs, Adjustment change) {
		var active = store.need(a.tenant(), "active", "sales", Info.class);
		if (lastWeek) {
			conflict(active.control().end().equals(LocalDate.now(ZoneId.of("Asia/Shanghai")).with(DayOfWeek.MONDAY)), "上周未完整入库，请查询最近完整周");
		}
		if (c != null) {
			conflict(c.snapshot().equals(active.id()), "批次已变化，请重新提问");
		}
		var v = versions.stream().filter(x -> x.rule().key().equals(p.metric())).findFirst().orElse(null);
		String version = v == null ? "" : v.id();
		if (c != null && p.metric().equals(c.plan().metric())) {
			conflict(c.version().equals(version), "口径已更新，请重新提问");
		}
		var s = store.need(a.tenant(), "snapshot", active.id(), Snapshot.class);
		var result = compute(s, a, p, v, change != null && "drill".equals(change.field()) ? change.value() : null, null);
		var executed = (Plan) result.get("plan");
		boolean remember = !"history".equals(parser) && (change == null || !"replay".equals(change.field()));
		access.confirm(r, a);
		String token = id();
		var previous = c == null ? null : c.recent();
		var recent = remember ? journal.record(a, s.id(), executed, version, previous) : previous;
		store.put(a.tenant(), "context", token, a.uid(),
			new Context(a.uid(), a.version(), s.id(), executed, version, System.currentTimeMillis() + 900000, recent));
		result.put("id", token);
		result.put("parser", parser);
		result.put("modelStatus", modelStatus);
		result.put("modelMs", modelMs);
		return result;
	}

	@org.springframework.scheduling.annotation.Scheduled(fixedDelay = 900000)
	void clean() {
		journal.clean();
		store.db.update("DELETE FROM asset WHERE kind='context' AND modified<?", java.sql.Timestamp.from(Instant.now().minusSeconds(900)));
	}

	@PostMapping("/feedback")
	Object feedback(@RequestBody Feedback data, HttpServletRequest r) {
		var a = access.actor(r, "query:feedback");
		a.require("query:run");
		check(data.reason() != null && List.of("口径有误", "筛选有误", "结果有误", "符合预期").contains(data.reason()), "无效反馈类型");
		if (data.dataset() != null) {
			return basis.submit(a, data, r);
		}
		var c = prior(a, data.parent());
		var ref = id();
		store.put(a.tenant(), "feedback", ref, a.uid(),
			Map.of("query", data.parent(), "reason", data.reason(), "snapshot", c.snapshot(), "plan", c.plan(), "version", c.version(), "policy", c.policy()));
		return Map.of("id", ref);
	}

	record Plan(String metric, String group, String region, String channel) {
	}

	record Feedback(String parent, String reason, String dataset) {
	}

	record Inference(Plan plan, String status) {
	}

	record Adjustment(String field, String value) {
	}

	record Question(String text, String parent, String mode, Adjustment adjustment, Datasets.Selection dataset, DialogueChoices.Input criteria,
		String previewStamp) {
	}

	record Line(String label, Number previous, Number current, Number delta, Double growth) {
	}

	record Context(long owner, String policy, String snapshot, Plan plan, String version, long expires, String recent) {
	}
}
