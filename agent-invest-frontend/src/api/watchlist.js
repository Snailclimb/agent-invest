import api from './index'

export const watchlistApi = {
  getGroups: () => api.get('/watchlist/groups'),
  createGroup: (name) => api.post('/watchlist/groups', { groupName: name }),
  deleteGroup: (id) => api.delete(`/watchlist/groups/${id}`),

  getGroupStocks: (groupId) => api.get(`/watchlist/groups/${groupId}/stocks`),
  addStock: (groupId, stockCode, stockName) =>
    api.post(`/watchlist/groups/${groupId}/stocks`, { stockCode, stockName }),
  reorderGroupStocks: (groupId, stockIds) =>
    api.put(`/watchlist/groups/${groupId}/stocks/reorder`, { stockIds }),
  removeStock: (stockId) => api.delete(`/watchlist/stocks/${stockId}`),
  updateNotes: (stockId, notes) =>
    api.put(`/watchlist/stocks/${stockId}/notes`, { notes }),
  updatePosition: (stockId, costPrice, volume) =>
    api.put(`/watchlist/stocks/${stockId}/position`, { costPrice, volume }),

  getAllStocks: () => api.get('/watchlist/stocks')
}
