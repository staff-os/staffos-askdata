
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import static io.staffos.askdata.Store.permit;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.DatasetReaders.Member;
import io.staffos.askdata.SourceController.Source;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

// 业务归属不参与数据授权，属性版本与配置修订分别校验。
final class SourceProperties {
	static final String KIND = "sourceProperties";
	private final Actor actor;
	private final Store store;
	private final boolean directory;

	SourceProperties(Actor actor, Store store, HttpServletRequest request) {
		this.actor = actor;
		this.store = store;
		directory = Boolean.TRUE.equals(request.getAttribute("staffDirectory"));
	}

	void list(Map<String, Object> catalog) {
		var cards = new HashMap<String, View>();
		for (var card : store.all(actor.tenant(), KIND, Card.class)) {
			cards.put(card.source(), view(card));
		}
		catalog.put("properties", cards);
		catalog.put("contactSearch", directory && actor.has("source:manage"));
	}

	private View view(Card card) {
		var person = card.owner();
		boolean mine = person != null && person.id().equals(Long.toString(actor.uid()));
		return new View(card.token(), card.description(), card.updated(), person != null, mine, directory ? person : null);
	}

	Object handle(String operation, Request input, SourceController controller, HttpServletRequest request) {
		var access = controller.access;
		var readers = new DatasetReaders(access, actor, request);
		if ("contacts".equals(operation)) {
			permit(directory);
			var result = readers.find(new DatasetReaders.Search(input.keyword(), input.page(), null));
			access.confirm(request, actor);
			return result;
		}
		check("save".equals(operation) && input.id() != null && input.revision() != null && input.revision() > 0 && input.original() != null, "请先选择连接");
		String name = input.name() == null ? "" : input.name().strip();
		String description = input.description() == null ? "" : input.description().replace("\r\n", "\n").strip();
		check(!name.isBlank() && name.length() <= 64 && name.codePoints().noneMatch(Character::isISOControl), "连接名称需要 1 至 64 个字符，不能包含控制字符");
		check(description.length() <= 300 && description.codePoints().noneMatch(c -> c != '\n' && Character.isISOControl(c)), "业务说明限 300 字，不能包含制表符或控制字符");
		// 先查询身份再锁连接，避免在数据库行锁内等待远端目录。
		Member person = null;
		if ("assign".equals(input.mode())) {
			permit(directory);
			check(input.contact() != null && !input.contact().isBlank(), "请选择负责人");
			var candidates = readers.find(new DatasetReaders.Search(null, null, java.util.List.of(input.contact()))).items();
			check(candidates.size() == 1, "负责人已失效或不在可选范围，请重新选择");
			person = candidates.get(0);
		} else if ("self".equals(input.mode())) {
			person = (Member) request.getAttribute("sourceOperator");
			permit(person != null && person.id().equals(Long.toString(actor.uid())));
		} else {
			check("clear".equals(input.mode()) || "keep".equals(input.mode()), "请选择交接方式");
		}
		access.confirm(request, actor);
		Member selected = person;
		return controller.tx.execute(status -> save(controller, input, name, description, selected));
	}

	private View save(SourceController controller, Request input, String name, String description, Member selected) {
		long t = actor.tenant();
		var source = controller.lockedSource(t, input.id());
		conflict(source.revision() == input.revision() && source.name().equals(input.original()), "连接已变更，请刷新后再编辑");
		var previous = verify(store, t, input.id(), input.token());
		var owner = "keep".equals(input.mode()) && previous != null ? previous.owner() : selected;
		boolean renamed = !source.name().equals(name);
		if (!renamed && previous != null && Objects.equals(owner, previous.owner()) && previous.description().equals(description)) {
			return view(previous);
		}
		if (renamed) {
			check(store.all(t, "source", Source.class).stream().noneMatch(s -> !s.id().equals(source.id()) && s.name().equalsIgnoreCase(name)),
				"已有同名连接，请换一个名称");
			var next = new Source(source.id(), name, source.ref(), source.object(), source.paused(), source.intervalMinutes(), source.revision());
			// 保留技术归属和配置版本，发布、映射、诊断、排期均按原标识继续。
			store.db.update("UPDATE asset SET content=?,modified=current_timestamp WHERE tenant=? AND kind='source' AND id=?",
				store.json.writeValueAsString(next), t, source.id());
		}
		var card = new Card(source.id(), Store.id(), description, owner, Instant.now());
		store.put(t, KIND, source.id(), actor.uid(), card);
		var changes = new java.util.ArrayList<String>();
		if (renamed) {
			changes.add("连接名称");
		}
		if (!description.equals(previous == null ? "" : previous.description())) {
			changes.add("业务说明");
		}
		if (!Objects.equals(owner, previous == null ? null : previous.owner())) {
			changes.add("负责人");
		}
		check(!changes.isEmpty(), "属性没有变化");
		store.run(t, source.id(), "PROPERTIES", "更新" + String.join("、", changes) + " · 配置仍为 v" + source.revision());
		return view(card);
	}

	static Card verify(Store store, long tenant, String id, String token) {
		var previous = store.get(tenant, KIND, id, Card.class);
		conflict(Objects.equals(token, previous == null ? null : previous.token()), "连接属性已更新，请刷新后再编辑");
		return previous;
	}

	record Request(String id, Integer revision, String original, String name, String description, String mode, String contact, String token, String keyword,
		Integer page) {
	}

	record Card(String source, String token, String description, Member owner, Instant updated) {
	}

	record View(String token, String description, Instant updated, boolean assigned, boolean mine, Member owner) {
	}
}
