import api from './index'

export const alertApi = {
  listRules: (params = {}) => api.get('/alerts/rules', { params }),
  draftFromWatchPoint: (data) => api.post('/alerts/draft-from-watch-point', data),
  createRule: (data) => api.post('/alerts/rules', data),
  updateRule: (id, data) => api.put(`/alerts/rules/${id}`, data),
  toggleRule: (id, enabled) => api.put(`/alerts/rules/${id}/toggle`, { enabled }),
  resetRule: (id) => api.put(`/alerts/rules/${id}/reset`),
  deleteRule: (id) => api.delete(`/alerts/rules/${id}`),
  backtestRule: (id, params = {}) => api.get(`/alerts/rules/${id}/backtest`, { params }),
  listScheduledNotifications: () => api.get('/alerts/scheduled-notifications'),
  toggleScheduledNotification: (taskId, enabled) => api.put(`/alerts/scheduled-notifications/${taskId}/toggle`, { enabled }),
  listEvents: (params = {}) => api.get('/alerts/events', { params }),
  listRecentEvents: (limit = 3) => api.get('/alerts/events/recent', { params: { limit } }),
  deleteEvent: (eventId) => api.delete(`/alerts/events/${eventId}`),
  listDeliveryLogs: (eventId) => api.get(`/alerts/events/${eventId}/delivery-logs`)
}
