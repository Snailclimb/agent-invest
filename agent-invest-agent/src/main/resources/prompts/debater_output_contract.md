## 结构化输出约定

每轮必须输出 <stance>、<confidence>、<core_argument>。
stance 只允许 BULLISH（看多）、BEARISH（看空）、NEUTRAL（中性）；confidence 为 0 到 1 的有限数值；core_argument 不能为空。
COUNTER、CONCEDE、REFINE 是针对论点的回应方式，只能写入正文，不能充当 stance。修订观点时明确给出修订后的投资方向。
