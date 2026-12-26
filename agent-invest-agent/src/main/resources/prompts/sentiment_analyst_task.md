请对 {{stock_description}} 进行舆情分析，输出适合右侧投研讨论区的短观点。

{{user_query_section}}
请按以下步骤操作：

1. 调用 `get_stock_sentiment` 查询 {{stock_code}} 的股吧热帖舆情（`limit=5`）。
2. 调用 `get_stock_guba_hot_comments` 获取 {{stock_code}} 的股吧高热评论。
3. 综合散户情绪和讨论热点，只输出 3 个短要点和 `<core_thesis>`，避免写成完整研报。
