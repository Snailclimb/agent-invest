import api from './index'

export const promptTemplateApi = {
  list: (agentRole) => api.get('/prompt-template/list', { params: { agentRole } }),
  active: (agentRole) => api.get('/prompt-template/active', { params: { agentRole } }),
  createVersion: (data) => api.post('/prompt-template/version', data),
  activateVersion: (agentRole, version) => api.post('/prompt-template/activate', { agentRole, version }),
  deleteTemplate: (agentRole, version) => api.delete(`/prompt-template/${agentRole}/${version}`),
  renameTemplate: (agentRole, version, name) => api.put(`/prompt-template/${agentRole}/${version}/rename`, { name })
}
