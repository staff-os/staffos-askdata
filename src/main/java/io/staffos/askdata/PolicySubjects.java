
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.Access.Policy;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

// 行列权限允许受限人员参与，不能套用数据集发布时的完整范围筛选。
final class PolicySubjects {
	private final StaffDirectory staff;
	private final Store store;
	private final Actor actor;

	PolicySubjects(Access access, Actor actor, HttpServletRequest req) {
		staff = new StaffDirectory(access, req);
		store = access.store;
		this.actor = actor;
	}

	Page find(Search query) {
		boolean user = "user".equals(query.kind());
		check(user || "org".equals(query.kind()), "请选择人员或组织");
		String prefix = query.kind() + "-";
		String word = query.keyword() == null ? "" : query.keyword().strip();
		int number = query.page() == null ? 1 : query.page();
		check(word.length() <= 60 && !word.contains("%") && word.chars().noneMatch(Character::isISOControl) && number >= 1 && number <= 10000, "请检查关键词和页码");
		boolean directory = staff.allowed(user);
		if (query.subject() != null) {
			check(query.subject().matches(prefix + "(0|[1-9][0-9]{0,18})") && !self(query.subject()), "请核对授权对象");
			Subject found = lookup(query.subject());
			return new Page(directory, found == null ? List.of() : List.of(found), false);
		}
		int start = (number - 1) * 10;
		if (!directory) {
			var matches = store.all(actor.tenant(), "policy", Policy.class).stream().filter(Access::valid).map(Policy::subject)
				.filter(k -> k.startsWith(prefix) && !self(k) && k.contains(word)).sorted().skip(start).limit(11).map(PolicySubjects::numberOnly).toList();
			return new Page(false, matches.stream().limit(10).toList(), matches.size() > 10);
		}
		if (word.replace("_", "").isBlank()) {
			return new Page(true, List.of(), false);
		}
		if (!user) {
			var orgs = organizations(word);
			return new Page(true, orgs.stream().skip(start).limit(10).toList(), orgs.size() > start + 10);
		}
		var data = staff.users(word, number);
		var items = new ArrayList<Subject>();
		for (var row : data.path("items")) {
			Subject person = person(row);
			if (person != null) {
				items.add(person);
			}
		}
		return new Page(true, items, data.path("total").asLong(0) > start + 10);
	}

	private boolean self(String key) {
		return key.equals("user-" + actor.uid());
	}

	static Subject numberOnly(String key) {
		return new Subject(key, "", "", "", "", false);
	}

	private Subject person(JsonNode row) {
		long id = row.path("id").asLong(-1);
		if (id < 0 || actor.uid() == id || !StaffDirectory.active(row)) {
			return null;
		}
		long org = row.path("primaryOrgId").asLong(-1);
		return new Subject("user-" + id, row.path("realName").asString(""), row.path("username").asString(""), row.path("primaryOrgName").asString(""),
			org < 0 ? "" : "org-" + org, true);
	}

	private List<Subject> organizations(String keyword) {
		var nodes = new ArrayDeque<JsonNode>();
		staff.organizations(keyword).forEach(nodes::add);
		var items = new ArrayList<Subject>();
		while (!nodes.isEmpty()) {
			var row = nodes.remove();
			row.path("children").forEach(nodes::add);
			long id = row.path("id").asLong(-1);
			if (id >= 0 && row.path("status").asInt(-1) == 1) {
				items.add(new Subject("org-" + id, row.path("orgName").asString(""), row.path("orgCode").asString(""), "", "", true));
			}
		}
		return items;
	}

	private Subject lookup(String key) {
		boolean user = key.startsWith("user-");
		if (!staff.allowed(user)) {
			Policy p = store.get(actor.tenant(), "policy", key, Policy.class);
			return p != null && Access.valid(p) ? numberOnly(key) : null;
		}
		if (user) {
			Subject p = person(staff.user(key.substring(5)));
			return p != null && key.equals(p.key()) ? p : null;
		}
		return organizations("").stream().filter(o -> o.key().equals(key)).findFirst().orElse(null);
	}

	Subject require(String key) {
		var subject = lookup(key);
		check(subject != null, "授权对象不可用或缺少有效问数策略，请重新选择");
		return subject;
	}

	record Search(String kind, String keyword, Integer page, String subject) {
	}

	record Subject(String key, String name, String code, String organization, String primary, boolean verified) {
	}

	record Page(boolean directory, List<Subject> items, boolean more) {
	}
}
