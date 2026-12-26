请对 {{stock_description}} 进行技术面分析，输出适合右侧投研讨论区的短观点。

{{user_query_section}}
请按以下步骤操作：

1. 调用 `get_stock_quote` 查询 {{stock_code}} 的实时行情。
2. 调用 `get_kline_data` 获取近 60 根日 K 数据（`period=day, days=60`）。
3. 调用 `get_technical_indicators` 计算技术指标（`days=60`）。
4. 综合 K 线形态以及 MA、MACD、RSI、布林带和量价信息，只输出 3 个短要点和 `<core_thesis>`，避免写成完整研报。

当前工具不提供 KDJ，不得推测或编造 K、D、J 数值。
