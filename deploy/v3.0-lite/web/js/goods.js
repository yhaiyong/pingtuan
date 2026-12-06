/* =========================================================================
 * 拼团商城 —— 商品目录 + 共用下单/弹窗逻辑
 * 被 index.html（列表页）和 detail.html（详情页）共用
 *
 * 依赖：js/common.js（AppConfig / AppUtils）必须在本文件之前加载
 * ========================================================================= */

/* 商品目录：goodsId / activityId / 价格必须与数据库一致 */
var GOODS = [
  { goodsId: '9890001', activityId: 100123, name: '手写MyBatis：渐进式源码实践', original: 100, deduction: 20,  target: 3, emoji: '📘', c1: '#1e3a8a', c2: '#3b82f6',
    desc: '全彩印刷，渐进式拆解 MyBatis 源码，配套手写实现。' },
  { goodsId: '9890002', activityId: 100202, name: '鬼灭之刃 灶门炭治郎 1/7 手办', original: 299, deduction: 60,  target: 2, emoji: '🗡️', c1: '#14532d', c2: '#22c55e',
    desc: '1/7 比例 PVC 涂装完成品，含日轮刀特效件与替换表情。' },
  { goodsId: '9890003', activityId: 100203, name: '海贼王 路飞 五档 GK 雕像',     original: 899, deduction: 200, target: 3, emoji: '👒', c1: '#7f1d1d', c2: '#f97316',
    desc: '五档尼卡形态 GK 雕像，高约 32cm，含岩石地台与武装色特效。' },
  { goodsId: '9890004', activityId: 100204, name: '火影忍者 鸣人 九尾模式 景品',   original: 199, deduction: 40,  target: 2, emoji: '🍥', c1: '#9a3412', c2: '#fb923c',
    desc: '九尾查克拉模式景品，约 18cm，含螺旋丸特效。' },
  { goodsId: '9890005', activityId: 100205, name: 'EVA 初号机 可动模型',           original: 459, deduction: 100, target: 2, emoji: '🤖', c1: '#3b0764', c2: '#a855f7',
    desc: '高可动拼装模型，含脐带电缆、粒子刀与替换手型。' },
  { goodsId: '9890006', activityId: 100206, name: '龙猫 Totoro 30cm 毛绒玩偶',     original: 129, deduction: 30,  target: 2, emoji: '🐾', c1: '#134e4a', c2: '#2dd4bf',
    desc: '30cm 龙猫毛绒玩偶，超柔短毛绒，可抱可枕。' },
  { goodsId: '9890007', activityId: 100207, name: '咒术回战 五条悟 亚克力立牌',    original: 69,  deduction: 15,  target: 2, emoji: '🖐️', c1: '#1e1b4b', c2: '#6366f1',
    desc: '五条悟「领域展开」亚克力立牌套装，含底座两枚。' }
];
GOODS.forEach(function (g) { g.pay = g.original - g.deduction; });

var BUYER_ACCOUNT = 'hnaxpj1274@sandbox.com';

/* ---------------------------------- 工具 ---------------------------------- */
function money(n) { return '￥' + Number(n).toFixed(0); }
function sleep(ms) { return new Promise(function (r) { setTimeout(r, ms); }); }

function toast(msg) {
  var t = document.getElementById('toast');
  if (!t) { alert(msg); return; }
  t.textContent = msg;
  t.classList.add('show');
  clearTimeout(t._timer);
  t._timer = setTimeout(function () { t.classList.remove('show'); }, 2800);
}

function findGoods(goodsId) {
  for (var i = 0; i < GOODS.length; i++) if (GOODS[i].goodsId === goodsId) return GOODS[i];
  return null;
}

/* ------------------------------ 试算（带限流重试）------------------------------
 * 拼团接口有 @RateLimiterAccessInterceptor(permitsPerSecond=1.0)，
 * 按 userId 每秒 1 次，遇到「接口限流」退避重试
 * ------------------------------------------------------------------------- */
async function fetchProduct(userId, goodsId, retry) {
  retry = retry || 0;
  var res = await fetch(AppConfig.groupBuyMarketUrl + '/api/v1/gbm/index/query_group_buy_market_config', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ userId: userId, source: 's01', channel: 'c01', goodsId: goodsId })
  }).then(function (r) { return r.json(); });

  if (res.code === '0000') return res.data;
  if (retry < 3 && (res.info || '').indexOf('限流') >= 0) {
    await sleep(2500);
    return fetchProduct(userId, goodsId, retry + 1);
  }
  return null;
}

/* ------------------------------- 支付确认弹窗 ------------------------------- */
function showPaymentConfirm(price, title) {
  var overlay = document.createElement('div');
  overlay.className = 'overlay';
  overlay.innerHTML =
    '<div class="modal">' +
      '<h3>支付确认</h3>' +
      '<p><span>' + (title || '商品金额') + '</span><b>' + money(price) + '</b></p>' +
      '<p><span>买家账号</span><b>' + BUYER_ACCOUNT + '</b></p>' +
      '<p><span>登录密码</span><b>111111</b></p>' +
      '<p><span>支付密码</span><b>111111</b></p>' +
      '<div class="hint">点「确认支付」→ 收银台选「账密登录」，用上面账号登录。<br>付款表单带时效签名，请勿停留过久。</div>' +
      '<div class="modal-buttons">' +
        '<button class="confirm-btn">确认支付</button>' +
        '<button class="cancel-btn">取消支付</button>' +
      '</div>' +
    '</div>';
  overlay.querySelector('.confirm-btn').onclick = function () {
    var form = document.querySelector('form');
    if (form) form.submit();
    overlay.remove();
  };
  overlay.querySelector('.cancel-btn').onclick = function () {
    document.querySelectorAll('form').forEach(function (f) { f.remove(); });
    overlay.remove();
  };
  document.body.appendChild(overlay);
}

/* --------------------------------- 下单 --------------------------------- */
function createOrder(goodsId, marketType, teamId, activityId, price, title) {
  var userId = AppUtils.getCurrentUserId();
  if (!userId) return;

  var body = { userId: userId, productId: goodsId, marketType: marketType };
  if (marketType === 1) { body.teamId = teamId || null; body.activityId = activityId; }

  toast('正在创建订单…');
  fetch(AppConfig.sPayMallUrl + '/api/v1/alipay/create_pay_order', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body)
  })
  .then(function (r) { return r.json(); })
  .then(function (json) {
    if (json.code !== '0000') { toast('下单失败：' + json.info); return; }
    document.querySelectorAll('form').forEach(function (f) { f.remove(); });
    document.body.insertAdjacentHTML('beforeend', json.data);
    showPaymentConfirm(price, title);
  })
  .catch(function (e) { toast('下单异常：' + e.message); });
}

/* ---------------------------- 团列表 → HTML 片段 ---------------------------- */
function teamsHtml(g, data) {
  var teams = (data && data.teamList) || [];
  if (!teams.length) {
    return '<div class="empty-team">还没有人开团，你可以做第一个 🎉</div>';
  }
  return teams.map(function (t) {
    var remain = t.targetCount - t.lockCount;
    return '<div class="team-row">' +
      '<span>👥 差 ' + remain + ' 人成团</span>' +
      '<span class="cd">' + t.validTimeCountdown + '</span>' +
      '<button class="btn join" data-act="join" data-goods="' + g.goodsId + '"' +
        ' data-team="' + t.teamId + '" data-activity="' + t.activityId + '">参与拼团</button>' +
      '</div>';
  }).join('');
}
