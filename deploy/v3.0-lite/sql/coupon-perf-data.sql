-- ============================================================================
-- 优惠券压测数据：1000 张可查询的券 + 1000 张可核销的券
-- coupon_no 前缀区分用途，便于压完精确清理
-- ============================================================================
USE `group_buy_market`;
SET SESSION cte_max_recursion_depth = 20000;

-- 查询压测用：CPQ + 13 位序号（16 字符）
INSERT IGNORE INTO user_coupon
    (coupon_no, user_id, activity_id, team_id, coupon_name, discount_amount,
     status, expire_time, create_time, update_time)
WITH RECURSIVE seq AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM seq WHERE n < 1000)
SELECT CONCAT('CPQ', LPAD(n, 13, '0')),
       CONCAT('perf-query-', n),
       100202,
       CONCAT('Q', LPAD(n, 7, '0')),
       '压测查询券', 60.00, 0,
       DATE_ADD(NOW(), INTERVAL 30 DAY), NOW(), NOW()
FROM seq;

-- 核销压测用：CPR + 13 位序号（16 字符）
INSERT IGNORE INTO user_coupon
    (coupon_no, user_id, activity_id, team_id, coupon_name, discount_amount,
     status, expire_time, create_time, update_time)
WITH RECURSIVE seq AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM seq WHERE n < 1000)
SELECT CONCAT('CPR', LPAD(n, 13, '0')),
       CONCAT('perf-redeem-', n),
       100202,
       CONCAT('R', LPAD(n, 7, '0')),
       '压测核销券', 60.00, 0,
       DATE_ADD(NOW(), INTERVAL 30 DAY), NOW(), NOW()
FROM seq;

SELECT CONCAT('查询券: ', COUNT(*)) FROM user_coupon WHERE coupon_no LIKE 'CPQ%';
SELECT CONCAT('核销券: ', COUNT(*)) FROM user_coupon WHERE coupon_no LIKE 'CPR%';
