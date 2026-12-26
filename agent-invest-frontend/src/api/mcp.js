import api from './index'

export const mcpApi = {
  list: () => api.get('/mcp/servers'),
  getById: (id) => api.get(`/mcp/servers/${id}`),
  create: (data) => api.post('/mcp/servers', data),
  update: (id, data) => api.put(`/mcp/servers/${id}`, data),
  delete: (id) => api.delete(`/mcp/servers/${id}`),
  test: (id) => api.post(`/mcp/servers/${id}/test`),
  tools: (id) => api.get(`/mcp/servers/${id}/tools`),
  setToolPermission: (id, toolName, allowed) => api.put(
    `/mcp/servers/${id}/tool-permission`,
    { toolName, allowed }
  )
}
