
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.Access.Policy;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class Policies {
	final Store db;
	final Access access;

	final DatasetPolicies datasets;

	Policies(Store db, Access access, DatasetPolicies datasets) {
		this.datasets = datasets;
		this.db = db;
		this.access = access;
	}

	@GetMapping("/policies")
	Object list(HttpServletRequest r, @RequestParam(defaultValue = "false") boolean workspace, @RequestParam(required = false) String dataset) {
		if (dataset != null) {
			return datasets.workspace(dataset, r);
		}
		var a = access.actor(r, "access:read");
		SourceController.manage(a);
		// 先读版本，再读内容。并发更新最多导致保存时要求刷新，不会把新版本绑定到旧内容。
		var heads = new HashMap<String, String>();
		if (workspace) {
			db.all(a.tenant(), "policyHead", Head.class).forEach(h -> heads.put(h.subject(), h.revision()));
		}
		var policies = db.all(a.tenant(), "policy", Policy.class);
		if (!workspace) {
			access.confirm(r, a);
			return policies;
		}
		var history = db.db.query("SELECT content FROM asset WHERE tenant=? AND kind='policyRevision' ORDER BY modified DESC,id LIMIT 200",
			(rs, i) -> db.json.readValue(rs.getString(1), Revision.class), a.tenant());
		access.confirm(r, a);
		return Map.of("policies", policies, "history", history, "heads", heads, "self", "user-" + a.uid(), "organization", "org-" + a.org(), "people",
			Boolean.TRUE.equals(r.getAttribute("staffDirectory")), "organizations", Boolean.TRUE.equals(r.getAttribute("staffOrganizations")));
	}

	private <T> T body(tools.jackson.databind.JsonNode input, Class<T> type) {
		try {
			var result = db.json.treeToValue(input, type);
			check(result != null, "缺少授权内容");
			return result;
		} catch (tools.jackson.core.JacksonException e) {
			throw new ResponseStatusException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY, "请检查授权字段和类型");
		}
	}

	static void validate(Actor a, Policy p) {
		check(p.subject() != null && p.subject().matches("(user|org)-[0-9]{1,19}") && !p.subject().equals("user-" + a.uid())
			&& !p.subject().equals("org-" + a.org()), "不能修改本人或当前主组织的授权");
		check(p.minGroup() >= 0 && p.minGroup() <= 10000 && p.regions() != null && p.metrics() != null && Access.REGIONS.containsAll(p.regions())
			&& Access.METRICS.containsAll(p.metrics()) && (!p.enabled() || !p.regions().isEmpty() && !p.metrics().isEmpty()), "无效的数据范围");
		check(p.domains() == null || !p.domains().isEmpty() && p.domains().size() <= 32
			&& p.domains().stream().allMatch(d -> d != null && d.matches("[^/]{1,24}(/[^/]{1,24}){0,2}") && d.equals(d.strip())), "请填写有效的业务域");
		check(!p.enabled() || Access.valid(p), "授权已过期");
		check(p.subject().matches("(user|org)-(0|[1-9][0-9]{0,18})"), "请输入标准的 StaffOS 编号");
		check(p.regions().stream().distinct().count() == p.regions().size() && p.metrics().stream().distinct().count() == p.metrics().size(), "范围不可重复");
	}

	static Decision decision(Policy policy, Policy other) {
		try {
			boolean personal = policy.subject().startsWith("user-");
			var effective = Access.resolve(personal ? policy : other, personal ? other : policy, false);
			return new Decision(effective, effective.domains() != null && effective.domains().isEmpty() ? "仅可查询授权基础指标" : "允许访问");
		} catch (ResponseStatusException denied) {
			return new Decision(null, !Access.valid(policy) || other != null && !Access.valid(other) ? "策略已停用或过期" : "区域或指标没有交集");
		}
	}

	// 请求中的对照策略只参与模拟。查询鉴权始终按 StaffOS 返回的主组织取交集。
	@PostMapping("/policies")
	@Transactional
	Object update(@RequestBody tools.jackson.databind.JsonNode input, @RequestParam(required = false) String dataset, HttpServletRequest r,
		@RequestParam(defaultValue = "save") String action, @RequestParam(defaultValue = "") String counterpart, @RequestParam(defaultValue = "") String base,
		@RequestParam(defaultValue = "") String stamp) {
		if (dataset != null) {
			if ("comparePeople".equals(action)) {
				return datasets.comparePeople(dataset, body(input, DatasetInspection.Pair.class), r);
			}
			if ("subjects".equals(action)) {
				return datasets.subjects(dataset, body(input, PolicySubjects.Search.class), r);
			}
			if ("inspect".equals(action)) {
				return datasets.inspect(dataset, body(input, DatasetInspection.Input.class), r);
			}
			if ("expiryPreview".equals(action) || "expiryApply".equals(action)) {
				return datasets.expiry(dataset, action, body(input, GrantExpiry.Request.class), r);
			}
			if ("transferPreview".equals(action) || "transferApply".equals(action)) {
				return datasets.transfer(dataset, action, body(input, GrantTransfer.Request.class), r);
			}
			return datasets.change(dataset, action, body(input, DatasetPolicies.Form.class), r);
		}
		var a = access.actor(r, "access:manage");
		SourceController.manage(a);
		if ("inspect".equals(action)) {
			return PolicyInspection.inspect(access, a, r, body(input, PolicyInspection.Input.class));
		}
		if ("subjects".equals(action)) {
			a.require("access:read");
			var search = body(input, PolicySubjects.Search.class);
			Store.permit(new StaffDirectory(access, r).allowed("user".equals(search.kind())));
			var page = new PolicySubjects(access, a, r).find(search);
			access.confirm(r, a);
			return new PolicySubjects.Page(true, page.items().stream().filter(o -> !o.key().equals("org-" + a.org())).toList(), page.more());
		}
		var p = body(input, Policy.class);
		validate(a, p);
		check(List.of("save", "preview", "apply").contains(action), "未知操作");
		boolean preview = "preview".equals(action);
		String key = p.subject();
		long t = a.tenant();
		check(counterpart.isEmpty() || counterpart.matches((key.startsWith("org-") ? "user" : "org") + "-[0-9]{1,19}"), "请选另一类授权主体");
		// 停用不依赖目录可用性，避免账号离职后无法撤权。无目录权限的管理员保留按编号首授能力。
		var target = p.enabled() && new StaffDirectory(access, r).allowed(key.startsWith("user-")) ? new PolicySubjects(access, a, r).require(key)
			: PolicySubjects.numberOnly(key);
		String primary = target.primary();
		db.db.queryForList("SELECT id FROM asset WHERE tenant=? AND kind='policy' AND id IN (?,?,?) ORDER BY id FOR UPDATE", String.class, t, key, primary,
			counterpart);
		var prior = db.get(t, "policy", key, Policy.class);
		var head = access.revision(t, key);
		var team = primary.isEmpty() ? null : db.get(t, "policy", primary, Policy.class);
		var other = counterpart.isEmpty() ? null : db.need(t, "policy", counterpart, Policy.class);
		var before = prior != null ? decision(prior, team) : team != null ? decision(team, null) : new Decision(null, "尚无授权");
		var after = decision(p, team);
		var simulated = other == null ? after : decision(p, other);
		access.confirm(r, a);
		if (!"save".equals(action)) {
			conflict(head.equals(base), "授权已更新，请刷新后重新编辑");
			var current = Store.hash(db.json.writeValueAsString(List.of(t, a.uid(), p, head, target, primary.isEmpty() ? "" : access.revision(t, primary),
				counterpart, counterpart.isEmpty() ? "" : access.revision(t, counterpart), before, after, simulated)));
			if (preview) {
				return Map.of("subject", target, "matched", team != null, "before", before, "after", after, "decision", simulated, "stamp", current);
			}
			conflict(current.equals(stamp), "预览已失效，请重新核对范围");
		}
		if (prior == null) {
			// 首次创建同一主体时只允许一个事务插入，避免后提交的新建覆盖先提交的策略。
			try {
				db.db.update("INSERT INTO asset(tenant,kind,id,owner_id,content) VALUES(?,?,?,?,?)", t, "policy", key, a.uid(), db.json.writeValueAsString(p));
			} catch (org.springframework.dao.DuplicateKeyException concurrent) {
				throw new ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT, "授权已存在，请刷新后再试");
			}
		}
		if (!p.equals(prior)) {
			var id = Store.id();
			if (prior != null) {
				db.put(t, "policy", key, a.uid(), p);
			}
			db.put(t, "policyHead", key, a.uid(), new Head(key, id));
			db.put(t, "policyRevision", id, a.uid(), new Revision(id, Long.toString(a.uid()), Instant.now(), prior, p));
		}
		return p;
	}

	@GetMapping("/audit")
	Object audit(HttpServletRequest r, @RequestParam Map<String, String> params) {
		boolean export = Boolean.parseBoolean(params.get("export"));
		if (export) {
			r.setAttribute("auditExport", true);
		}
		var a = access.actor(r, "audit:read");
		SourceController.manage(a);
		var result = new AuditSearch(db, a.tenant(), params).read(export);
		access.confirm(r, a);
		return result;
	}

	record Head(String subject, String revision) {
	}

	record Revision(String id, String actor, Instant time, Policy before, Policy after) {
	}

	record Decision(Policy effective, String reason) {
	}
}
