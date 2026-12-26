import api from './index'

export const notificationConfigApi = {
  getConfig: () => api.get('/notification-config'),
  saveConfig: (data) => api.put('/notification-config', data),
  testChannel: (channelId, config) => api.put('/notification-config/test', { channelId, config })
}
