-- ============================================================================
-- 拼团 v3.0 —— 成团发券 + 门店核销 + 动态线程池配置
-- 库：s-pay-mall-ddd-market（小商城）
-- 可重复执行
-- ============================================================================
USE `s-pay-mall-ddd-market`;

-- ---------------------------- 券模板 ----------------------------
CREATE TABLE IF NOT EXISTS `coupon_template` (
  `id`               int NOT NULL AUTO_INCREMENT,
  `coupon_id`        varchar(16)  NOT NULL COMMENT '券模板ID',
  `coupon_name`      varchar(64)  NOT NULL COMMENT '券名称',
  `discount_amount`  decimal(8,2) NOT NULL COMMENT '优惠金额',
  `threshold_amount` decimal(8,2) NOT NULL DEFAULT '0.00' COMMENT '使用门槛',
  `valid_days`       int          NOT NULL DEFAULT '7' COMMENT '有效期（天）',
  `status`           tinyint(1)   NOT NULL DEFAULT '1' COMMENT '1启用 0停用',
  `create_time`      datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`      datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_coupon_id` (`coupon_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='券模板';

-- ---------------------------- 用户券 ----------------------------
-- 幂等发券靠 uk_user_team_coupon：同一用户 + 同一团队 + 同一券模板，只会有一张
CREATE TABLE IF NOT EXISTS `user_coupon` (
  `id`               bigint       NOT NULL AUTO_INCREMENT,
  `coupon_no`        varchar(32)  NOT NULL COMMENT '券码（核销用）',
  `user_id`          varchar(64)  NOT NULL,
  `coupon_id`        varchar(16)  NOT NULL COMMENT '券模板ID',
  `coupon_name`      varchar(64)  NOT NULL,
  `team_id`          varchar(16)  NOT NULL DEFAULT '' COMMENT '来源团ID',
  `order_id`         varchar(16)  NOT NULL DEFAULT '' COMMENT '来源订单',
  `discount_amount`  decimal(8,2) NOT NULL,
  `threshold_amount` decimal(8,2) NOT NULL DEFAULT '0.00',
  `status`           tinyint(1)   NOT NULL DEFAULT '0' COMMENT '0未使用 2已核销 3已过期',
  `store_id`         varchar(32)           DEFAULT NULL COMMENT '核销门店',
  `verify_time`      datetime              DEFAULT NULL COMMENT '核销时间',
  `expire_time`      datetime     NOT NULL,
  `create_time`      datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`      datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_coupon_no` (`coupon_no`),
  UNIQUE KEY `uk_user_team_coupon` (`user_id`,`team_id`,`coupon_id`),
  KEY `idx_user` (`user_id`),
  KEY `idx_team` (`team_id`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户券';

-- ------------------------- 线程池动态配置 -------------------------
CREATE TABLE IF NOT EXISTS `coupon_pool_config` (
  `id`          int NOT NULL AUTO_INCREMENT,
  `pool_name`   varchar(32) NOT NULL COMMENT '线程池名称',
  `core_size`   int NOT NULL DEFAULT '8',
  `max_size`    int NOT NULL DEFAULT '32',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pool_name` (`pool_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='线程池动态配置';

-- ---------------------------- 种子数据 ----------------------------
INSERT INTO `coupon_template` (coupon_id, coupon_name, discount_amount, threshold_amount, valid_days, status)
VALUES ('CPN_TEAM_10', '成团奖励券 10 元', 10.00, 99.00, 7, 1)
ON DUPLICATE KEY UPDATE update_time = now();

INSERT INTO `coupon_template` (coupon_id, coupon_name, discount_amount, threshold_amount, valid_days, status)
VALUES ('CPN_TEAM_30', '成团奖励券 30 元', 30.00, 199.00, 7, 1)
ON DUPLICATE KEY UPDATE update_time = now();

INSERT INTO `coupon_pool_config` (pool_name, core_size, max_size)
VALUES ('couponNotifyPool', 8, 32)
ON DUPLICATE KEY UPDATE update_time = now();

SELECT 'coupon_template' AS t, count(*) AS n FROM coupon_template
UNION ALL SELECT 'user_coupon', count(*) FROM user_coupon
UNION ALL SELECT 'coupon_pool_config', count(*) FROM coupon_pool_config;
