
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.Access.Policy;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import tools.jackson.databind.JsonNode;

// 只使用经过 Access 核验的本人会话。平台用户目录与问数个人策略有不同的可见范围。
final class DatasetReaders {
	private static final int SIZE = 10;
	private final Access access;
	private final Actor actor;
	private final StaffDirectory staff;
	private final boolean directory;

	DatasetReaders(Access access, Actor actor, HttpServletRequest request) {
		this.access = access;
		this.actor = actor;
		staff = new StaffDirectory(access, request);
		directory = staff.allowed(true);
	}

	Page find(Search search) {
		if (search.ids() != null) {
			return new Page(directory, resolve(search.ids()), false);
		}
		String keyword = search.keyword() == null ? "" : search.keyword().strip();
		int page = search.page() == null ? 1 : search.page();
		check(keyword.length() <= 60 && !keyword.contains("%") && keyword.chars().noneMatch(Character::isISOControl) && page > 0 && page <= 10000, "请检查搜索词和页码");
		int offset = (page - 1) * SIZE;
		if (directory) {
			if (keyword.replace("_", "").isBlank()) {
				return new Page(true, List.of(), false);
			}
			var data = staff.users(keyword, page);
			var items = new ArrayList<Member>();
			for (var row : data.path("items")) {
				var m = member(row);
				if (m != null) {
					items.add(m);
				}
			}
			return new Page(true, items, data.path("total").asLong(0) > offset + SIZE);
		}
		actor.require("access:read");
		var matches = access.store.all(actor.tenant(), "policy", Policy.class).stream().filter(p -> p.subject().startsWith("user-") && eligible(p))
			.map(p -> p.subject().substring(5)).filter(id -> selectable(id) && id.contains(keyword)).sorted().skip(offset).limit(SIZE + 1L).map(Member::number)
			.toList();
		return new Page(false, matches.stream().limit(SIZE).toList(), matches.size() > SIZE);
	}

	private boolean selectable(String id) {
		return id != null && id.matches("0|[1-9][0-9]{0,17}") && !id.equals(Long.toString(actor.uid()));
	}

	private static boolean eligible(Policy policy) {
		return policy != null && Access.valid(policy) && SourceController.fullScope(policy);
	}

	// 发布前逐人重查，不能信任浏览器提供的姓名或候选项。
	List<Member> verify(List<String> ids) {
		var members = resolve(ids);
		check(members.size() == ids.size(), "有读者无法通过权限核验，请返回第一步检查读者");
		return members;
	}

	private List<Member> resolve(List<String> ids) {
		check(ids.size() <= 50 && new HashSet<>(ids).size() == ids.size() && ids.stream().allMatch(this::selectable), "最多选择 50 位其他读者，不能重复");
		var members = new ArrayList<Member>();
		for (var id : ids) {
			if (directory) {
				var m = member(staff.user(id));
				if (m != null && id.equals(m.id())) {
					members.add(m);
				}
			} else {
				actor.require("access:read");
				if (eligible(access.store.get(actor.tenant(), "policy", "user-" + id, Policy.class))) {
					members.add(Member.number(id));
				}
			}
		}
		return members;
	}

	private Member member(JsonNode row) {
		String id = Long.toString(row.path("id").asLong(-1));
		if (!selectable(id) || !StaffDirectory.active(row)) {
			return null;
		}
		long org = row.path("primaryOrgId").asLong(-1);
		Policy user = access.store.get(actor.tenant(), "policy", "user-" + id, Policy.class);
		Policy team = access.store.get(actor.tenant(), "policy", "org-" + org, Policy.class);
		if ((user == null && team == null && !access.steward.equals(actor.tenant() + ":" + id)) || (user != null && !eligible(user))
			|| (team != null && !eligible(team))) {
			return null;
		}
		return new Member(id, row.path("username").asString(""), row.path("realName").asString(""), row.path("primaryOrgName").asString(""));
	}

	record Member(String id, String account, String name, String organization) {
        static Member number(String id) {
            return new Member(id, "", "", "");
        }
    }

	record Search(String keyword, Integer page, List<String> ids) {
	}

	record Page(boolean directory, List<Member> items, boolean more) {
	}
}
