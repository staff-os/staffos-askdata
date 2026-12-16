-- 用账本基表独立复算，保留没有事件的区域。分母为零时比例为 NULL。
WITH windows(period,begin_day) AS (
    VALUES ('previous',DATE '2026-11-30'),('current',DATE '2026-12-07')
), areas(area) AS (
    VALUES ('合计'),('华东'),('华北'),('西南')
), counts AS (
    SELECT w.period,a.area,count(e.event_id) AS n,
           sum(CASE WHEN e.kind='收' THEN e.cents WHEN e.kind='退' THEN 0 END) AS paid,
           sum(CASE WHEN e.kind='退' THEN e.cents WHEN e.kind='收' THEN 0 END) AS refund
    FROM windows w CROSS JOIN areas a
    LEFT JOIN events e ON e.day>=w.begin_day AND e.day<w.begin_day+7
       AND e.tenant=0 AND e.state='成功' AND (a.area='合计' OR e.region=a.area)
    GROUP BY w.period,a.area
)
SELECT json_object_agg(area||'/'||period,
       json_build_object('count',n,'paid',paid,'refund',refund,'net',paid-refund,
                         'ratio',round(100.0*refund/nullif(paid,0),2))) FROM counts;
