import api from './index'

export const memoryConfigApi = {
  getConfig: () => api.get('/memory-config'),
  saveConfig: (data) => api.put('/memory-config', data)
}
