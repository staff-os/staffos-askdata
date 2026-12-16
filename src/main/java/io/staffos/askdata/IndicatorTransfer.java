
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;

import io.staffos.askdata.DatasetIndicators.Catalog;
import io.staffos.askdata.DatasetIndicators.Form;
import io.staffos.askdata.Datasets.Attribute;
import io.staffos.askdata.Datasets.Head;
import io.staffos.askdata.IndicatorMath.Plan;
import java.util.List;

/** 续接保留编码、计算方法和依赖编码，目标公式必须绑定本版已发布的计划。 */
final class IndicatorTransfer {
	private IndicatorTransfer() {
	}

	static Source find(Store store, long tenant, Head head, String kind) {
		Head old = DatasetPredecessor.find(store, tenant, head, kind);
		if (old == null) {
			return null;
		}
		var catalog = store.need(tenant, kind, old.id() + ":" + old.version(), Catalog.class);
		if (catalog.items().isEmpty()) {
			return null;
		}
		var fields = old.spec().outputs().stream().map(f -> new Attribute(f.label(), f.role(), f.op())).toList();
		return new Source(old, catalog.items(), fields);
	}

	static Original require(Store store, long tenant, Head head, String kind, Form form, Catalog current) {
		var ref = form.transfer();
		check(form.origin().isEmpty() && "".equals(form.base()), "续接仅用于本版尚未发布的指标，不能同时恢复历史版本");
		var rule = form.rule();
		conflict(current.find(rule.code()) == null, "本版已有同编码指标，请刷新");
		var source = find(store, tenant, head, kind);
		conflict(source != null && source.head().version() == ref.version(), "来源数据集已变化，请刷新");
		var old = source.items().stream().filter(p -> p.rule().code().equals(rule.code()) && p.id().equals(ref.id())).findFirst();
		conflict(old.isPresent(), "原指标与来源版本不一致，请刷新");
		var plan = old.get();
		check(plan.rule().op().equals(rule.op()), "续接时请保留原统计方法，如需变更请新建指标");
		if (rule.atTime()) {
			var time = source.fields().stream().filter(f -> f.label().equals(plan.rule().timeField())).findFirst();
			check(time.isPresent() && head.spec().outputs().stream().anyMatch(f -> f.label().equals(rule.timeField()) && f.role().equals(time.get().role())),
				"续接时请保留时间字段的日期或月份粒度");
		}
		return new Original(source.head(), plan);
	}

	record Link(int version, String id) {
	}

	record Source(Head head,List<Plan> items,List<Attribute> fields){
        Overview overview(){
            return new Overview(head.version(),items,fields);
        }
    }

	record Overview(int version, List<Plan> items, List<Attribute> fields) {
	}

	record Original(Head head,Plan plan){
        void verify(Plan next){
            var oldCodes=plan.dependencies().stream().map(p->p.rule().code()).toList();
            var nextCodes=next.dependencies().stream().map(p->p.rule().code()).toList();
            check(oldCodes.equals(nextCodes),"请按原公式顺序选择本版同编码的上游指标");
        }

        IndicatorMath.Line total(Store store,long tenant){
            var snapshot=store.need(tenant,"datasetValues",head.id()+":"+head.version(),DatasetModel.Snapshot.class);
            return new IndicatorMath(head,snapshot).run(plan,"","","").total();
        }
    }
}
