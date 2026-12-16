
package io.staffos.askdata;

import io.staffos.askdata.Datasets.Head;

/** 沿同一数据集查找最近发布指定资产的版本，遇到撤回停止。 */
final class DatasetPredecessor {
	private DatasetPredecessor() {
	}

	static Head find(Store store, long tenant, Head head, String kind) {
		if (head.version() <= 1) {
			return null;
		}
		// 撤回版没有快照。将它与发布过目标资产的版本一起排序，防止跨过撤回点。
		String sql = "SELECT v.id FROM asset v LEFT JOIN asset b ON b.tenant=v.tenant AND b.id=v.id AND b.kind=? "
			+ "LEFT JOIN asset s ON s.tenant=v.tenant AND s.id=v.id AND s.kind='datasetValues' "
			+ "WHERE v.tenant=? AND v.kind='datasetVersion' AND v.id LIKE ? AND v.id<>? AND (b.id IS NOT NULL OR s.id IS NULL) "
			+ "ORDER BY LENGTH(v.id) DESC,v.id DESC LIMIT 1";
		var keys = store.db.queryForList(sql, String.class, kind, tenant, head.id() + ":%", head.id() + ":" + head.version());
		if (keys.isEmpty()) {
			return null;
		}
		var key = keys.get(0);
		var old = store.need(tenant, "datasetVersion", key, Head.class);
		if (!old.active() || !head.id().equals(old.id()) || !head.owner().equals(old.owner()) || old.version() >= head.version()) {
			return null;
		}
		return old;
	}
}
