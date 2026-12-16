
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.permit;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.Access.Policy;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.web.server.ResponseStatusException;

// 只读核对销售流水的数据范围，不替目标用户发起业务查询。
final class PolicyInspection {
	private PolicyInspection() {
	}

	static Result inspect(Access access, Actor actor, HttpServletRequest request, Input input) {
		actor.require("access:read");
		String key = input.subject();
		check(key != null && key.matches("(user|org)-(0|[1-9][0-9]{0,18})"), "请从目录选择人员或组织");
		boolean person = key.startsWith("user-");
		permit(new StaffDirectory(access, request).allowed(person));
		check(input.metric() == null || Access.METRICS.contains(input.metric()), "请选择销售基础指标");
		check(input.region() == null || Access.REGIONS.contains(input.region()), "请选择销售区域");
		var subject = new PolicySubjects(access, actor, request).require(key);
		var result = evaluate(access, actor, subject, input);
		access.confirm(request, actor);
		return result;
	}

	static Result evaluate(Access access, Actor actor, PolicySubjects.Subject subject, Input input) {
		String key = subject.key();
		boolean person = key.startsWith("user-");
		String org = person ? subject.primary() : key;
		var store = access.store;
		// 单条查询取得同一时刻的两层策略。请求不能指定对照组织。
		var rules = store.db.query("SELECT content FROM asset WHERE tenant=? AND kind='policy' AND id IN (?,?)",
			(rs, i) -> store.json.readValue(rs.getString(1), Policy.class), actor.tenant(), key, org);
		var personal = person ? rules.stream().filter(p -> p.subject().equals(key)).findFirst().orElse(null) : null;
		var team = rules.stream().filter(p -> p.subject().equals(org)).findFirst().orElse(null);
		boolean bootstrap = person && access.steward.equals(actor.tenant() + ":" + key.substring(5));
		return explain(subject, personal, team, bootstrap, input);
	}

	private static Result explain(PolicySubjects.Subject subject, Policy personal, Policy team, boolean bootstrap, Input input) {
		var reasons = new ArrayList<String>();
		Policy effective = null;
		String summary;
		try {
			effective = Access.resolve(personal, team, bootstrap);
			summary = personal != null && team != null ? "个人与主组织取交集" : personal != null ? "仅个人策略" : team != null ? "仅组织策略" : "首次管理员配置";
			if (personal != null) {
				restrictions("个人", personal, input, reasons);
			}
			if (team != null) {
				restrictions("组织", team, input, reasons);
			}
		} catch (ResponseStatusException denied) {
			if (denied.getStatusCode().value() != 403) {
				throw denied;
			}
			summary = "无可用范围";
			if (personal == null && team == null) {
				reasons.add("尚未配置数据授权");
			}
			if (personal != null && !Access.valid(personal)) {
				reasons.add(personal.enabled() ? "个人策略已过期" : "个人策略已停用");
			}
			if (team != null && !Access.valid(team)) {
				reasons.add(team.enabled() ? "组织策略已过期" : "组织策略已停用");
			}
			if (reasons.isEmpty() && personal != null && team != null) {
				if (java.util.Collections.disjoint(personal.regions(), team.regions())) {
					reasons.add("个人与组织的区域没有交集");
				}
				if (java.util.Collections.disjoint(personal.metrics(), team.metrics())) {
					reasons.add("个人与组织的指标没有交集");
				}
			}
			if (reasons.isEmpty()) {
				reasons.add("数据范围不可用，请重新核对");
			}
		}
		return new Result(subject, personal, team, effective, summary, reasons, Instant.now());
	}

	private static void restrictions(String source, Policy p, Input input, List<String> reasons) {
		if (input.region() != null && !p.regions().contains(input.region())) {
			reasons.add(source + "策略未开放" + input.region());
		}
		if (input.metric() != null && !p.metrics().contains(input.metric())) {
			reasons.add(source + "策略未开放所选基础指标");
		}
		if (Boolean.TRUE.equals(input.channel()) && !p.channel()) {
			reasons.add(source + "策略禁止按渠道筛选或分组");
		}
	}

	record Input(String subject, String region, String metric, Boolean channel) {
	}

	record Result(PolicySubjects.Subject subject, Policy personal, Policy organization, Policy effective, String reason, List<String> restrictions,
		Instant checkedAt) {
	}

}
