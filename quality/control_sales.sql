-- 只读销售视图，独立复算金额和分组，金额按分。适用于本次租户 0 合成账本。
SELECT CASE WHEN day < '2026-12-07' THEN 'previous' ELSE 'current' END AS period_key,
       region,
       COUNT(*) AS n,
       SUM(CASE WHEN kind = '收' THEN cents ELSE 0 END) AS received,
       SUM(CASE WHEN kind = '退' THEN cents ELSE 0 END) AS refunded,
       SUM(CASE WHEN kind = '收' THEN cents ELSE -cents END) AS net_amount
  FROM sales_view
 WHERE tenant = 0 AND state = '成功'
   AND day >= '2026-11-30' AND day < '2026-12-14'
 GROUP BY 1, 2
 ORDER BY 1, 2;
