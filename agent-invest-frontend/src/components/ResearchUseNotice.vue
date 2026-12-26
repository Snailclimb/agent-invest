<template>
  <details class="research-use-notice">
    <summary>
      <strong>研究辅助说明</strong>
      <span>仅供个人学习和研究，不构成投资建议。</span>
    </summary>
    <div class="notice-body">
      <p>模型可能遗漏信息或生成错误内容，行情及资讯可能延迟。请核实数据来源、时间和工具证据，自行判断风险。</p>
      <p>字段核对不等于全文真实；历史价格复盘不证明策略有效，也未计入手续费、滑点和可成交性。</p>
      <p>项目不承诺第三方数据的商业使用授权或服务可用性。模型给出的动作、目标价和止损价不能直接作为交易指令。</p>
    </div>
  </details>
</template>

<style scoped>
.research-use-notice {
  flex-shrink: 0;
  min-width: 0;
  padding: 7px 28px;
  border-bottom: 1px solid var(--border-secondary);
  background: var(--bg-secondary);
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.6;
}
summary { cursor: pointer; overflow-wrap: anywhere; }
summary strong { margin-right: 10px; color: var(--text-secondary); font-weight: 400; }
summary:focus-visible { outline: 2px solid var(--el-color-primary); outline-offset: 3px; }
.notice-body { max-height: 160px; overflow: auto; padding-top: 4px; }
p { margin: 4px 0; overflow-wrap: anywhere; }
@media (max-width: 768px) {
  .research-use-notice { padding: 8px 16px; }
}
</style>
