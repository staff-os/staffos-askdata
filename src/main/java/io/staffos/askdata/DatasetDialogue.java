
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.Datasets.Frame;
import io.staffos.askdata.Datasets.Selection;
import io.staffos.askdata.DialogueParser.Intent;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.Duration;
import java.net.URI;
import java.net.http.HttpRequest;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** 仅保存短期规范化计划。恢复和追问均从当前身份可见的快照重新计算。 */
@Component
class DatasetDialogue {
	private static final String KIND = "datasetTurn";
	private final Store store;
	private final Datasets datasets;
	private final RemoteJson remote;
	@Value("${ask.model.url:}")
	String url;
	@Value("${ask.model:}")
	String model;
	@Value("${ask.model.key:}")
	String key;

	DatasetDialogue(Store store, Datasets datasets, RemoteJson remote) {
		this.store = store;
		this.datasets = datasets;
		this.remote = remote;
	}

	private String prefix(Actor a, Frame f) {
		return f.head().id() + ":" + a.uid() + ":";
	}

	private String stamp(Actor actor, Frame f) {
		return Store.hash(store.json.writeValueAsString(List.of(actor.tenant(), actor.uid(), actor.version(), f.head().id(), f.head().digest(),
			f.head().version(), f.scope().stamp, f.book().id(), f.registry().id())));
	}

	private void prune(Actor actor, Frame f, boolean clear) {
		var sql = "DELETE FROM asset WHERE tenant=? AND kind=? AND owner_id=? AND id LIKE ?";
		if (clear) {
			store.db.update(sql, actor.tenant(), KIND, actor.uid(), prefix(actor, f) + "%");
		} else {
			store.db.update(sql + " AND modified < ?", actor.tenant(), KIND, actor.uid(), "%",
				java.sql.Timestamp.from(Instant.now().minus(Duration.ofDays(1))));
		}
	}

	private List<Turn> history(Actor actor, Frame f) {
		String stamp = stamp(actor, f);
		var rows = store.db.query("SELECT content FROM asset WHERE tenant=? AND kind=? AND owner_id=? AND id LIKE ? ORDER BY modified DESC,id LIMIT 40",
			(rs, i) -> store.json.readValue(rs.getString(1), Turn.class), actor.tenant(), KIND, actor.uid(), prefix(actor, f) + "%");
		return rows.stream().filter(t -> t.available(stamp)).toList();
	}

	Turn previous(Actor actor, Frame f, String id) {
		check(id != null && id.matches("[a-f0-9-]{36}"), "请指定有效的查询步骤");
		var turn = available(actor, f, id);
		conflict(turn != null, "历史已清空、过期或授权发生变化，请重新提问");
		return turn;
	}

	Turn available(Actor actor, Frame f, String id) {
		var turn = id == null ? null : store.get(actor.tenant(), KIND, prefix(actor, f) + id, Turn.class);
		return turn != null && turn.available(stamp(actor, f)) ? turn : null;
	}

	void lockStep(Actor actor, Frame f, String id) {
		var keys = store.db.queryForList("SELECT id FROM asset WHERE tenant=? AND kind=? AND owner_id=? AND id=? FOR UPDATE", String.class, actor.tenant(),
			KIND, actor.uid(), prefix(actor, f) + id);
		conflict(!keys.isEmpty(), "原步骤不可用，请重新提问");
	}

	Object handle(Actor actor, Sales.Question request, HttpServletRequest req) {
		String mode = request.mode();
		boolean stars = List.of("star", "stars", "unstar", "starRun").contains(mode);
		check(stars || List.of("dialog", "history", "resume", "forget", "suggest", "choices", "refine", "reframePreview", "reframe").contains(mode),
			"未知的数据集问数模式");
		var pick = request.dataset();
		var f = datasets.open(actor, pick);
		conflict(f.book().id().equals(pick.vocabulary()) && f.registry().id().equals(pick.indicators()), "目录已变化，请刷新数据集");
		if (stars) {
			return new QuestionStars(store, datasets, this, actor, f, stamp(actor, f)).handle(request, req);
		}
		if ("forget".equals(mode) || "history".equals(mode)) {
			datasets.confirm(actor, f, req);
			prune(actor, f, "forget".equals(mode));
			var items = history(actor, f);
			datasets.confirm(actor, f, req);
			return Map.of("items", items);
		}
		if ("suggest".equals(mode)) {
			check(request.parent() == null, "请在新问题中使用改写");
			var result = suggest(f, request.text());
			datasets.confirm(actor, f, req);
			return result;
		}
		var from = request.parent() == null ? null : previous(actor, f, request.parent());
		boolean replay = "resume".equals(mode);
		check(!replay || from != null, "请选择历史查询");
		var parser = new DialogueParser(f, datasets.snapshot(actor, f));
		if ("reframePreview".equals(mode) || "reframe".equals(mode)) {
			return reframe(actor, f, request, req, from, parser);
		}
		Intent intent;
		if ("choices".equals(mode) || "refine".equals(mode)) {
			check(request.criteria() != null && (from == null || Objects.toString(request.text(), "").isBlank() && "".equals(pick.filter())), "请从原有步骤调整筛选");
			var base = from == null ? parser.resolve(request.text(), pick, null) : from.intent();
			var choices = new DialogueChoices(f, parser, base, request.criteria());
			if ("choices".equals(mode)) {
				var page = choices.page();
				datasets.confirm(actor, f, req);
				if (from != null) {
					previous(actor, f, from.id());
				}
				return page;
			}
			intent = choices.applied();
		} else {
			intent = replay ? from.intent() : parser.resolve(request.text(), pick, from == null ? null : from.intent());
		}
		var answer = evaluate(f, parser, intent);
		datasets.confirm(actor, f, req);
		if (from != null) {
			previous(actor, f, from.id());
		}
		var turn = replay ? from : remember(actor, f, request.parent(), intent);
		return Map.of("turn", turn, "answer", answer);
	}

	private Object reframe(Actor actor, Frame frame, Sales.Question request, HttpServletRequest req, Turn from, DialogueParser parser) {
		var pick = request.dataset();
		check(from != null && Objects.toString(request.text(), "").isBlank() && "".equals(pick.filter()) && "".equals(pick.value()), "请从已有结果调整口径，筛选条件需单独修改");
		var next = parser.reframe(pick, from.intent());
		var prior = evaluate(frame, parser, from.intent());
		var answer = evaluate(frame, parser, next);
		check(!prior.measure().equals(answer.measure()) || !prior.op().equals(answer.op()) || !prior.group().equals(answer.group())
			|| !Objects.equals(from.intent().query().column(), next.query().column()), "请先修改度量、汇总方式或分组");
		var digest = Store.hash(store.json.writeValueAsString(List.of(from.stamp(), from.id(), next, answer)));
		datasets.confirm(actor, frame, req);
		previous(actor, frame, from.id());
		if ("reframePreview".equals(request.mode())) {
			return Map.of("stamp", digest, "answer", answer);
		}
		conflict(digest.equals(request.previewStamp()), "试算已失效，请重新核对口径");
		return Map.of("turn", remember(actor, frame, from.id(), next), "answer", answer);
	}

	Turn remember(Actor actor, Frame f, String parent, Intent intent) {
		prune(actor, f, false);
		var turn = new Turn(Store.id(), parent, stamp(actor, f), Instant.now(), intent);
		store.put(actor.tenant(), KIND, prefix(actor, f) + turn.id(), actor.uid(), turn);
		return turn;
	}

	Datasets.Answer evaluate(Frame f, DialogueParser parser, Intent intent) {
		return aggregate(f, parser, intent).answer();
	}

	Datasets.Aggregate aggregate(Frame f, DialogueParser parser, Intent intent) {
		var parsed = intent.query();
		var metric = f.registry().items().stream().filter(p -> p.rule().name().equals(parsed.measure())).findFirst().orElse(null);
		var snapshot = parser.narrow(intent, metric);
		var clean = new Selection(f.head().id(), f.head().version(), parsed.measure(), parsed.op(), parsed.group(), "", "");
		return metric == null ? Datasets.aggregate(f.scope().view, clean, parsed, snapshot)
			: datasets.countedIndicator(f.scope().view, clean, parsed, snapshot, metric);
	}

	private Object suggest(Frame f, String text) {
		check(text != null && !text.isBlank() && text.length() <= 180, "请输入需要改写的问题");
		check(!url.isBlank() && !model.isBlank(), "未配置模型，可以直接使用字段查询");
		var names = f.scope().view.spec().outputs();
		var menu = Map.of("维度", names.stream().filter(v -> !v.numeric()).map(DatasetModel.Field::label).toList(), "度量",
			names.stream().filter(DatasetModel.Field::numeric).map(DatasetModel.Field::label).toList(), "指标",
			f.registry().items().stream().map(p -> p.rule().name()).toList());
		String prompt = "将问题转成 JSON 数组，只输出数组本身，格式为 [度量或指标名,行维度名,汇总词,列维度名]。字段名必须来自目录。一个度量可以同时按两个不同维度分组，按提问顺序分别填入第二和第四项。汇总词仅限平均、最大、最小，求和、统计总量或使用指标时填空字符串。未指定的维度填空字符串。示例（仅演示格式）：“按区域和月份统计销量”输出 [\"销量\",\"区域\",\"\",\"月份\"]，“各部门平均成本”输出 [\"成本\",\"部门\",\"平均\",\"\"]，“总收入”输出 [\"总收入\",\"\",\"\",\"\"]。若问题含筛选条件、多个度量、不在目录内的字段或无法确定，返回 []。禁止输出 SQL、解释或具体数据值。当前目录为 "
			+ store.json.writeValueAsString(menu);
		try {
			var body = Map.of("model", model, "temperature", 0, "max_tokens", 80, "chat_template_kwargs", Map.of("enable_thinking", false), "messages",
				List.of(Map.of("role", "system", "content", prompt), Map.of("role", "user", "content", text)));
			var req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(store.json.writeValueAsString(body)));
			if (!key.isBlank()) {
				req.header("Authorization", "Bearer " + key);
			}
			var content = remote.send(req.build(), false).path("choices").path(0).path("message").path("content").asString();
			var a = store.json.readTree(content);
			if (a != null && a.isArray() && (a.size() == 3 || a.size() == 4 && a.get(3).isString()) && a.get(0).isString() && a.get(1).isString()
				&& a.get(2).isString()) {
				String m = a.get(0).asString();
				String g = a.get(1).asString();
				String op = a.get(2).asString();
				String col = a.size() == 4 ? a.get(3).asString() : "";
				if ((menu.get("度量").contains(m) || menu.get("指标").contains(m) && op.isEmpty()) && (g.isEmpty() || menu.get("维度").contains(g))
					&& (col.isEmpty() || !g.isEmpty() && !col.equals(g) && menu.get("维度").contains(col)) && List.of("", "平均", "最大", "最小").contains(op)) {
					String rewrite = (g.isEmpty() ? "" : "按" + g + (col.isEmpty() ? "" : "和" + col)) + "统计" + op + m;
					var p = f.scanner().parse(rewrite);
					boolean axes = f.registry().items().stream().filter(v -> v.rule().name().equals(m))
						.allMatch(v -> g.isEmpty() || v.rule().axes().contains(g) && (col.isEmpty() || v.rule().axes().contains(col)));
					if (axes && p.measure().equals(m) && p.group().equals(g) && Objects.toString(p.column(), "").equals(col)
						&& p.op().equals(Datasets.operation(op, ""))) {
						return Map.of("rewrite", rewrite, "model", model);
					}
				}
			}
		} catch (ResponseStatusException | tools.jackson.core.JacksonException | IllegalArgumentException e) {
			return Map.of("message", "模型暂时不可用或格式有误，请按示例提问或使用字段查询。");
		}
		return Map.of("message", "没有得到明确的可用口径，请手动选择度量和分组。");
	}

	record Turn(String id,String parent,String stamp,Instant time,Intent intent){
        boolean available(String current){
            return Objects.equals(stamp,current)&&time.plus(Duration.ofDays(1)).isAfter(Instant.now());
        }
    }
}
