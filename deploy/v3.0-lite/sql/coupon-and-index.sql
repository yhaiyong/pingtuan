-- ============================================================================
-- 优惠券发放 / 核销 + 索引优化 + 慢查询
-- 目标库：group_buy_market
-- ============================================================================
USE `group_buy_market`;

-- ---------------------------------------------------------------- 用户券实例
CREATE TABLE IF NOT EXISTS `user_coupon` (
    `id`               bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '自增ID',
    `coupon_no`        varchar(32)     NOT NULL COMMENT '券码（核销凭据，全局唯一）',
    `user_id`          varchar(64)     NOT NULL COMMENT '用户ID',
    `activity_id`      bigint          NOT NULL COMMENT '拼团活动ID',
    `team_id`          varchar(8)      NOT NULL COMMENT '来源拼团组队ID',
    `coupon_name`      varchar(64)     NOT NULL COMMENT '券名称',
    `discount_amount`  decimal(10, 2)  NOT NULL COMMENT '优惠面额',
    `status`           tinyint         NOT NULL DEFAULT 0 COMMENT '状态：0未使用 1已核销 2已过期',
    `store_id`         varchar(32)     DEFAULT NULL COMMENT '核销门店ID',
    `redeem_time`      datetime        DEFAULT NULL COMMENT '核销时间',
    `redeem_operator`  varchar(32)     DEFAULT NULL COMMENT '核销操作人',
    `expire_time`      datetime        NOT NULL COMMENT '过期时间',
    `create_time`      datetime        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`      datetime        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    -- 幂等发券的硬保证：同一团队 + 同一用户只能发一张
    UNIQUE KEY `uq_team_user` (`team_id`, `user_id`),
    -- 核销/查询走唯一索引
    UNIQUE KEY `uq_coupon_no` (`coupon_no`),
    -- 用户维度查券列表
    KEY `idx_user_status` (`user_id`, `status`),
    -- 门店核销统计
    KEY `idx_store_time` (`store_id`, `redeem_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户优惠券';

-- ---------------------------------------------------------------- 核销流水（含重复核销审计）
CREATE TABLE IF NOT EXISTS `coupon_redeem_log` (
    `id`          bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '自增ID',
    `coupon_no`   varchar(32)     NOT NULL COMMENT '券码',
    `store_id`    varchar(32)     NOT NULL COMMENT '门店ID',
    `operator`    varchar(32)     NOT NULL COMMENT '操作人',
    `result`      tinyint         NOT NULL COMMENT '结果：1成功 2重复核销 3券不存在 4已过期',
    `create_time` datetime        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_coupon_no` (`coupon_no`),
    KEY `idx_store_time` (`store_id`, `create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='优惠券核销流水';

-- ---------------------------------------------------------------- 索引优化
-- 锁单链路：queryNoPayMarketPayOrderByOutTradeNo(userId, outTradeNo) 原来只能走 (user_id, activity_id)
SET @exist := (SELECT COUNT(*) FROM information_schema.statistics
               WHERE table_schema = 'group_buy_market' AND table_name = 'group_buy_order_list'
                 AND index_name = 'idx_user_outtrade');
SET @sql := IF(@exist = 0,
    'ALTER TABLE `group_buy_order_list` ADD INDEX `idx_user_outtrade` (`user_id`, `out_trade_no`)',
    'SELECT "idx_user_outtrade already exists"');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 试算链路：按活动查在拼的团
SET @exist := (SELECT COUNT(*) FROM information_schema.statistics
               WHERE table_schema = 'group_buy_market' AND table_name = 'group_buy_order'
                 AND index_name = 'idx_activity_status');
SET @sql := IF(@exist = 0,
    'ALTER TABLE `group_buy_order` ADD INDEX `idx_activity_status` (`activity_id`, `status`, `valid_end_time`)',
    'SELECT "idx_activity_status already exists"');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 通知任务：原来只有 uq_uuid，按 team_id 查是全表扫描
SET @exist := (SELECT COUNT(*) FROM information_schema.statistics
               WHERE table_schema = 'group_buy_market' AND table_name = 'notify_task'
                 AND index_name = 'idx_team_id');
SET @sql := IF(@exist = 0,
    'ALTER TABLE `notify_task` ADD INDEX `idx_team_id` (`team_id`)',
    'SELECT "idx_team_id already exists"');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 通知任务：定时扫待执行任务
SET @exist := (SELECT COUNT(*) FROM information_schema.statistics
               WHERE table_schema = 'group_buy_market' AND table_name = 'notify_task'
                 AND index_name = 'idx_status_time');
SET @sql := IF(@exist = 0,
    'ALTER TABLE `notify_task` ADD INDEX `idx_status_time` (`notify_status`, `create_time`)',
    'SELECT "idx_status_time already exists"');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 发券补偿任务：扫「已支付但没券」的明细
SET @exist := (SELECT COUNT(*) FROM information_schema.statistics
               WHERE table_schema = 'group_buy_market' AND table_name = 'group_buy_order_list'
                 AND index_name = 'idx_status_update');
SET @sql := IF(@exist = 0,
    'ALTER TABLE `group_buy_order_list` ADD INDEX `idx_status_update` (`status`, `update_time`)',
    'SELECT "idx_status_update already exists"');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------------------- 慢查询
-- 阈值 50ms（压测场景下 20ms 以上都值得看，但 50ms 噪音更少）
SET GLOBAL slow_query_log = ON;
SET GLOBAL long_query_time = 0.05;
SET GLOBAL log_output = 'TABLE';
SET GLOBAL min_examined_row_limit = 0;
