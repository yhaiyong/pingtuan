-- ============================================================================
-- 拼团 v3.0 —— 动漫周边商品种子数据（可重复执行）
--
-- 依赖的表：sku / group_buy_activity / sc_sku_activity / group_buy_discount
-- 原有商品保留：9890001《手写MyBatis：渐进式源码实践》
-- 新增商品：9890002 ~ 9890007（6 个动漫周边，2~3 人团，直减优惠）
--
-- 执行：
--   docker exec -i mysql mysql -uroot -p'<密码>' < anime-goods.sql
-- ============================================================================

-- ============================================================================
USE `group_buy_market`;

-- ---------- 幂等清理（只删本文件造的数据）----------
DELETE FROM sku              WHERE goods_id    IN ('9890002','9890003','9890004','9890005','9890006','9890007');
DELETE FROM sc_sku_activity  WHERE goods_id    IN ('9890002','9890003','9890004','9890005','9890006','9890007');
DELETE FROM group_buy_activity WHERE activity_id IN (100202,100203,100204,100205,100206,100207);
DELETE FROM group_buy_discount WHERE discount_id IN ('25101702','25101703','25101704','25101705','25101706','25101707');

-- ---------- 1. 商品（sku）----------
INSERT INTO sku (source, channel, goods_id, goods_name, original_price) VALUES
('s01','c01','9890002','鬼灭之刃 灶门炭治郎 1/7 比例手办',        299.00),
('s01','c01','9890003','海贼王 蒙奇·D·路飞 五档 GK 雕像',          899.00),
('s01','c01','9890004','火影忍者 漩涡鸣人 九尾模式 景品',          199.00),
('s01','c01','9890005','新世纪福音战士 EVA 初号机 可动模型',       459.00),
('s01','c01','9890006','龙猫 Totoro 30cm 毛绒玩偶',               129.00),
('s01','c01','9890007','咒术回战 五条悟 亚克力立牌组',              69.00);

-- ---------- 2. 优惠（group_buy_discount，ZJ=直减）----------
INSERT INTO group_buy_discount (discount_id, discount_name, discount_desc, discount_type, market_plan, market_expr, tag_id) VALUES
('25101702','手办直减','动漫周边 直减 60 元',   0,'ZJ','60', NULL),
('25101703','雕像直减','GK 雕像 直减 200 元',   0,'ZJ','200',NULL),
('25101704','景品直减','景品手办 直减 40 元',   0,'ZJ','40', NULL),
('25101705','模型直减','拼装模型 直减 100 元',  0,'ZJ','100',NULL),
('25101706','毛绒直减','毛绒玩偶 直减 30 元',   0,'ZJ','30', NULL),
('25101707','周边直减','周边小物 直减 15 元',   0,'ZJ','15', NULL);

-- ---------- 3. 拼团活动（group_buy_activity）----------
-- group_type=0 自动成团；target 为成团人数；valid_time 单位分钟
-- tag_id / tag_scope 置 NULL，避免人群标签限制导致某些用户看不到活动
INSERT INTO group_buy_activity
(activity_id, activity_name, discount_id, group_type, take_limit_count, target, valid_time, status, start_time, end_time, tag_id, tag_scope) VALUES
(100202,'鬼灭之刃手办 2人团',   '25101702',0,1,2,180,1,'2025-01-01 00:00:00','2029-12-31 23:59:59',NULL,NULL),
(100203,'海贼王雕像 3人团',     '25101703',0,1,3,180,1,'2025-01-01 00:00:00','2029-12-31 23:59:59',NULL,NULL),
(100204,'火影景品 2人团',       '25101704',0,1,2,180,1,'2025-01-01 00:00:00','2029-12-31 23:59:59',NULL,NULL),
(100205,'EVA初号机 2人团',      '25101705',0,1,2,180,1,'2025-01-01 00:00:00','2029-12-31 23:59:59',NULL,NULL),
(100206,'龙猫毛绒 2人团',       '25101706',0,1,2,180,1,'2025-01-01 00:00:00','2029-12-31 23:59:59',NULL,NULL),
(100207,'五条悟立牌 2人团',     '25101707',0,1,2,180,1,'2025-01-01 00:00:00','2029-12-31 23:59:59',NULL,NULL);

-- ---------- 4. 渠道商品与活动关联（sc_sku_activity）----------
INSERT INTO sc_sku_activity (source, channel, activity_id, goods_id) VALUES
('s01','c01',100202,'9890002'),
('s01','c01',100203,'9890003'),
('s01','c01',100204,'9890004'),
('s01','c01',100205,'9890005'),
('s01','c01',100206,'9890006'),
('s01','c01',100207,'9890007');

-- ---------- 5. 校验 ----------
SELECT s.goods_id, s.goods_name, s.original_price,
       d.market_expr AS 直减, a.activity_id, a.target AS 成团人数
FROM sku s
JOIN sc_sku_activity m ON m.goods_id = s.goods_id AND m.source = s.source AND m.channel = s.channel
JOIN group_buy_activity a ON a.activity_id = m.activity_id
JOIN group_buy_discount d ON d.discount_id = a.discount_id
WHERE s.goods_id BETWEEN '9890001' AND '9890007'
ORDER BY s.goods_id;
