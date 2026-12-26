import api from './index'

export const portfolioApi = {
  getOverview: (config = {}) => api.get('/portfolio/overview', config)
}
