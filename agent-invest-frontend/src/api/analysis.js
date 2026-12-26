import api from './index'

export const analysisApi = {
  initiate: (data) => api.post('/analysis/initiate', data),
  cancel: (sessionId) => api.post(`/analysis/session/${encodeURIComponent(sessionId)}/cancel`),
  prepareResume: (sessionId, after = 0) => api.post(`/analysis/session/${encodeURIComponent(sessionId)}/resume`, null, { params: { after } }),
  getEvidence: (sessionId) => api.get(`/analysis/session/${sessionId}/evidence`),
  listHistory: (params) => api.get('/analysis/history', { params }),
  listHistorySummary: (limit = 3) => api.get('/analysis/history/summary', { params: { limit } }),
  exportMarkdownReport: (sessionId) => api.get(`/analysis/report/${sessionId}/markdown`),
  deleteHistoryByStockCode: (stockCode) => api.delete(`/analysis/history/${stockCode}`),
  deleteSession: (sessionId) => api.delete(`/analysis/session/${sessionId}`),
  retryVerification: (sessionId) => api.post(`/analysis/verification/session/${encodeURIComponent(sessionId)}/retry`),
  getReview: (stockCode, params) => api.get(`/analysis/verification/review/${stockCode}`, { params }),
  getSkillReview: (sessionId) => api.get(`/analysis/report/${sessionId}/skill-review`)
}
