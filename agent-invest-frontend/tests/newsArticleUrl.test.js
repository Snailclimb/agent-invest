import test from 'node:test'
import assert from 'node:assert/strict'
import { newsArticleUrl } from '../src/utils/newsArticleUrl.js'

test('新闻原文保留正常 HTTP(S) 地址及查询参数', () => {
  assert.equal(newsArticleUrl(' https://finance.eastmoney.com/a/202610023888328174.html '), 'https://finance.eastmoney.com/a/202610023888328174.html')
  assert.equal(newsArticleUrl('http://example.com/news?id=1#content'), 'http://example.com/news?id=1#content')
})

test('缺少链接、内部 loc 和非网页协议进入本地详情，不打开无效外链', () => {
  for (const value of [null, '', '/missing', 'javascript:alert(1)', 'data:text/html,test', 'https://user:secret@example.com/', 'http://dps.baidu.com/data/finance_stock_express_news/a', 'https://DPS.BAIDU.COM/data/a']) {
    assert.equal(newsArticleUrl(value), '')
  }
})
