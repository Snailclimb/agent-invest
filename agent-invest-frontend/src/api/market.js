import api from './index'

export const marketApi = {
  getQuote: (code) => api.get(`/market/quote/${code}`),
  getQuotes: (codes) => api.get('/market/quote', { params: { codes: codes.join(',') } }),
  getKLine: (code, period = 'day', days = 90) =>
    api.get(`/market/kline/${code}`, { params: { period, days } }),
  getKLineResult: (code, period = 'day', days = 90) =>
    api.get(`/market/kline/${code}/result`, { params: { period, days } }),
  search: (keyword) => api.get('/market/search', { params: { keyword } }),
  getStatus: () => api.get('/market/status'),
  getSentiment: () => api.get('/market/sentiment'),
  getLimitPools: () => api.get('/market/sentiment/limit-pools'),
  getNewsBoards: (limit = 12) => api.get('/market/news/boards', { params: { limit } }),
  getNewsOverview: (limit = 4) => api.get('/market/news/overview', { params: { limit } }),
  analyzeNews: (title, content = '') => api.post('/market/news/analyze', { title, content }),
  getResearchSnapshot: (code, sections = 'quote', signal, refresh = false, background = false) =>
    api.get(`/market/stocks/${code}/research-snapshot`, {
      params: { sections, refresh: refresh || undefined, background: background || undefined }, signal
    })
}
