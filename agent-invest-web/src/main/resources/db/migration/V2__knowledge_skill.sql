-- =====================================================
-- 知识技能模块 (Knowledge Skill)
-- V2 迁移
-- =====================================================

-- 知识技能表
CREATE TABLE IF NOT EXISTS knowledge_skill (
    id              BIGSERIAL PRIMARY KEY,
    user_id         BIGINT REFERENCES "user"(id) ON DELETE CASCADE,
    name            VARCHAR(100) NOT NULL,
    description     TEXT NOT NULL,
    skill_content   TEXT NOT NULL,
    summary_text    TEXT,
    tags            JSONB DEFAULT '[]'::JSONB,
    source_refs     JSONB,
    version         INT NOT NULL DEFAULT 1,
    is_active       BOOLEAN NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(name)
);

CREATE INDEX IF NOT EXISTS idx_skill_user ON knowledge_skill(user_id);
CREATE INDEX IF NOT EXISTS idx_skill_active ON knowledge_skill(is_active);

-- 技能版本历史表
CREATE TABLE IF NOT EXISTS knowledge_skill_history (
    id              BIGSERIAL PRIMARY KEY,
    skill_id        BIGINT NOT NULL REFERENCES knowledge_skill(id) ON DELETE CASCADE,
    version         INT NOT NULL,
    description     TEXT NOT NULL,
    skill_content   TEXT NOT NULL,
    summary_text    TEXT,
    created_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(skill_id, version)
);

CREATE INDEX IF NOT EXISTS idx_skill_history_skill ON knowledge_skill_history(skill_id);

-- 策略-技能关联表
CREATE TABLE IF NOT EXISTS strategy_skill (
    strategy_id     BIGINT NOT NULL REFERENCES strategy(id) ON DELETE CASCADE,
    skill_id        BIGINT NOT NULL REFERENCES knowledge_skill(id) ON DELETE CASCADE,
    priority        INT NOT NULL DEFAULT 0,
    PRIMARY KEY (strategy_id, skill_id)
);

-- 分析会话技能快照表
CREATE TABLE IF NOT EXISTS session_skill_snapshot (
    session_id      VARCHAR(50) NOT NULL,
    skill_id        BIGINT NOT NULL,
    skill_name      VARCHAR(100) NOT NULL,
    skill_version   INT NOT NULL,
    PRIMARY KEY (session_id, skill_id)
);

CREATE INDEX IF NOT EXISTS idx_session_skill_session ON session_skill_snapshot(session_id);

-- =====================================================
-- 系统预置 Skill（user_id = NULL）
-- =====================================================

INSERT INTO knowledge_skill (user_id, name, description, skill_content, tags, version, is_active)
VALUES (
    NULL,
    'graham_value_investing',
    '格雷厄姆价值投资分析方法。适用于评估股票的内在价值、安全边际和长期投资潜力，侧重基本面和财务指标。',
    E'# 格雷厄姆价值投资分析框架\n\n## 核心原则\n1. **安全边际**：买入价格应显著低于内在价值，建议至少 1/3 折价\n2. **市场先生**：市场是服务你的工具，不是指导你的主人；利用市场情绪波动而非被其驱动\n3. **内在价值**：基于企业未来盈利能力的现值，而非当前市场价格\n\n## 分析步骤\n1. **盈利能力评估**：检查过去 7-10 年的平均盈利能力和盈利稳定性\n2. **资产价值评估**：计算净流动资产价值（流动资产 - 全部负债）\n3. **内在价值估算**：基于正常化 EPS × 合理 PE（15-20 倍）\n4. **安全边际判断**：当前价格是否低于内在价值的 2/3\n5. **财务健康检查**：流动比率、长期负债、分红连续性\n\n## 关键指标参考\n- PE < 15（进取型投资者）/ PE < 20（防御型投资者上限）\n- PB < 1.5 或 PB × PE < 22.5（格雷厄姆数）\n- 流动比率 > 2.0\n- 长期债务不超过净流动资产\n- 连续 10 年以上分红记录\n- 过去 10 年盈利下降不超过 2 次（超 5%）\n\n## 风险识别要点\n- 价值陷阱：低估值但有合理原因（行业衰退、管理不善）\n- 会计操纵：关注非经常性损益、现金流与利润的背离\n- 周期性误判：周期股在利润高点时 PE 最低，容易误判',
    '["VALUE", "FUNDAMENTAL"]'::JSONB,
    1, true
) ON CONFLICT (name) DO NOTHING;

INSERT INTO knowledge_skill (user_id, name, description, skill_content, tags, version, is_active)
VALUES (
    NULL,
    'livermore_key_price',
    '利弗莫尔关键价位交易哲学。适用于识别趋势转折点和关键支撑阻力位，侧重价格行为和市场情绪周期判断。',
    E'# 利弗莫尔关键价位交易分析框架\n\n## 核心原则\n1. **关键价位**：价格在关键整数关口或历史密集成交区的突破或回落，是趋势变化的核心信号\n2. **耐心等待**：最大的利润来自"坐着等"，而不是频繁交易\n3. **试探性建仓**：先小仓位试探，确认趋势后再加仓（金字塔加仓法）\n4. **市场情绪周期**：市场经历积累 → 上涨 → 派发 → 下跌四个阶段\n\n## 分析步骤\n1. **识别当前阶段**：通过量价关系判断市场处于积累/上涨/派发/下跌哪个阶段\n2. **定位关键价位**：找出历史重要支撑/阻力位、整数关口、密集成交区\n3. **观察突破信号**：价格是否放量突破关键价位，还是假突破回落\n4. **确认趋势强度**：通过成交量变化、价格持续性确认趋势是否健康\n5. **制定交易计划**：入场点、止损点、加仓点、目标价位\n\n## 关键信号参考\n- **突破信号**：放量突破关键阻力位（成交量较前 5 日均量增加 50% 以上）\n- **假突破信号**：突破后 3 日内回落至关键位下方\n- **积累信号**：价格窄幅震荡 + 成交量萎缩 + 偶尔出现大单吃货\n- **派发信号**：价格高位震荡 + 成交量放大 + 频繁出现长上影线',
    '["TECHNICAL", "PRICE_ACTION"]'::JSONB,
    1, true
) ON CONFLICT (name) DO NOTHING;

INSERT INTO knowledge_skill (user_id, name, description, skill_content, tags, version, is_active)
VALUES (
    NULL,
    'lynch_growth',
    '彼得·林奇成长股选股方法。适用于从日常生活中发现投资机会，侧重公司故事的逻辑自洽性和 PEG 估值。',
    E'# 彼得·林奇成长股选股分析框架\n\n## 核心原则\n1. **投资你了解的**：从日常生活和工作中发现优质公司，而非追逐热点\n2. **公司故事**：每只股票背后都有一个故事，关键是这个故事是否讲得通\n3. **六种公司分类**：缓慢增长型、稳定增长型、快速增长型、周期型、困境反转型、资产富余型\n\n## 分析步骤\n1. **分类定位**：确定目标公司属于六种类型中的哪一种\n2. **故事逻辑审查**：公司增长故事是否自洽（为什么能增长？增长动力是什么？）\n3. **PEG 估值**：PE / 盈利增长率 < 1 为低估，= 1 为合理，> 1 为高估\n4. **财务体检**：负债率、现金流、库存变化、机构持仓比例\n5. **日常验证**：产品是否在身边被越来越多地使用\n\n## 关键指标参考\n- PEG < 1.0（核心估值指标）\n- 负债权益比 < 0.5（快速增长型公司）\n- 经营现金流 > 净利润（盈利质量）\n- 机构持仓比例 < 50%（尚未被充分发掘）\n- 同类公司比较：行业排名、市场份额趋势',
    '["GROWTH", "FUNDAMENTAL"]'::JSONB,
    1, true
) ON CONFLICT (name) DO NOTHING;