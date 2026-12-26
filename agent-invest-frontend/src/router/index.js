import { createRouter, createWebHistory } from 'vue-router'

const routes = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/Login.vue'),
    meta: { requiresAuth: false }
  },
  {
    path: '/',
    component: () => import('@/views/Layout.vue'),
    meta: { requiresAuth: true },
    children: [
      {
        path: '',
        name: 'Overview',
        component: () => import('@/views/Overview.vue'),
        meta: { title: '市场总览' }
      },
      {
        path: 'research',
        name: 'StockResearch',
        component: () => import('@/views/Analysis.vue'),
        meta: { title: '个股研究' }
      },
      {
        path: 'portfolio',
        name: 'Portfolio',
        component: () => import('@/views/Portfolio.vue'),
        meta: { title: '持仓看板' }
      },
      {
        path: 'strategy',
        name: 'Strategy',
        component: () => import('@/views/Strategy.vue'),
        meta: { title: '分析策略' }
      },
      {
        path: 'skill',
        name: 'Skill',
        component: () => import('@/views/Skill.vue'),
        meta: { title: 'Agent 能力' }
      },
      {
        path: 'history',
        name: 'History',
        component: () => import('@/views/History.vue'),
        meta: { title: '分析记录' }
      },
      {
        path: 'alerts',
        name: 'Alerts',
        component: () => import('@/views/Alerts.vue'),
        meta: { title: '预警中心' }
      },
      {
        path: 'system/monitor',
        name: 'SystemMonitor',
        component: () => import('@/views/SystemMonitor.vue'),
        meta: { title: '系统监控' }
      },
      {
        path: 'news',
        name: 'News',
        component: () => import('@/views/News.vue'),
        meta: { title: '市场动态' }
      },
      {
        path: 'analysis-review/:stockCode',
        name: 'AnalysisReviewDetail',
        component: () => import('@/views/AnalysisReview.vue'),
        meta: { title: '分析复盘' }
      }
    ]
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

// 路由守卫
router.beforeEach((to) => {
  const token = localStorage.getItem('token')

  if (to.meta.requiresAuth !== false && !token) {
    return '/login'
  }
})

export default router
