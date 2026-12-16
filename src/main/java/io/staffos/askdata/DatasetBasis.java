
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;

import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.DatasetDialogue.Turn;
import io.staffos.askdata.Datasets.Frame;
import io.staffos.askdata.DialogueParser.Intent;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.Objects;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 依据只从本人的有效步骤和当前授权快照重算。反馈按步骤串行，不复制筛选值或结果。 */
@Component
class DatasetBasis {
	private static final String KIND = "datasetFeedback";
	private final Datasets datasets;
	private final DatasetDialogue dialogue;
	private final Store store;

	DatasetBasis(Datasets datasets, DatasetDialogue dialogue, Store store) {
		this.datasets = datasets;
		this.dialogue = dialogue;
		this.store = store;
	}

	private static String key(Actor actor, Frame frame, Turn step) {
		return frame.head().id() + ":" + actor.uid() + ":" + step.id();
	}

	private Receipt find(Actor actor, Frame frame, Turn step) {
		var entry = store.get(actor.tenant(), KIND, key(actor, frame, step), Entry.class);
		return entry == null ? null : entry.receipt();
	}

	Proof read(Actor actor, Sales.Question input, HttpServletRequest req) {
		var pick = input.dataset();
		check(Objects.toString(input.text(), "").isBlank() && "".equals(pick.filter()) && "".equals(pick.value()), "核对依据时不能修改问题或条件");
		var frame = datasets.open(actor, pick);
		conflict(frame.book().id().equals(pick.vocabulary()) && frame.registry().id().equals(pick.indicators()), "目录已变化，请刷新数据集");
		var step = dialogue.previous(actor, frame, input.parent());
		var prior = dialogue.available(actor, frame, step.parent());
		var snapshot = datasets.snapshot(actor, frame);
		var result = dialogue.aggregate(frame, new DialogueParser(frame, snapshot), step.intent());
		var answer = result.answer();
		var stat = result.stat();
		var op = answer.op();
		if (answer.calculation() != null) {
			var plan = answer.calculation().plan();
			op = "filter".equals(plan.rule().op()) ? plan.left().rule().op() : plan.rule().op();
		}
		var receipt = actor.has("query:feedback") ? find(actor, frame, step) : null;
		datasets.confirm(actor, frame, req);
		dialogue.previous(actor, frame, step.id());
		return new Proof(step.id(), step.time(), frame.head().time(), answer.total(), answer.rows(), op, stat == null ? null : stat.count(),
			stat != null && "avg".equals(op) ? stat.result("sum") : null, prior == null ? null : prior.intent(), receipt);
	}

	@Transactional
	public Receipt submit(Actor actor, Sales.Feedback input, HttpServletRequest req) {
		check(input.dataset().matches("[a-f0-9-]{36}"), "请指定有效数据集");
		var frame = datasets.current(actor, input.dataset());
		var step = dialogue.previous(actor, frame, input.parent());
		dialogue.lockStep(actor, frame, step.id());
		var receipt = find(actor, frame, step);
		if (receipt == null) {
			receipt = new Receipt(Store.id(), input.reason(), Instant.now());
			store.put(actor.tenant(), KIND, key(actor, frame, step), actor.uid(), new Entry(input.dataset(), frame.head().version(), step.id(), receipt));
		} else {
			conflict(receipt.reason().equals(input.reason()), "本步已有其他反馈，重新打开查询依据即可核对");
		}
		datasets.confirm(actor, frame, req);
		dialogue.previous(actor, frame, step.id());
		return receipt;
	}

	record Receipt(String id, String reason, Instant time) {
	}

	record Entry(String dataset, int version, String step, Receipt receipt) {
	}

	record Proof(String step, Instant time, Instant published, String total, int rows, String operation, Integer valid, String sum, Intent prior,
		Receipt receipt) {
	}
}
