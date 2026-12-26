import api from './index'

export const systemMonitorApi = {
  overview: (signal, onResponseDuration) => api.get('/system/monitor/overview', { signal, timeout: 10000, onResponseDuration })
}
