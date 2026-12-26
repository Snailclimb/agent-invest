<template>
  <div class="login-container">
    <header class="login-brand">
      <svg width="32" height="32" viewBox="0 0 28 28" fill="none" aria-hidden="true">
        <rect width="28" height="28" rx="8" fill="var(--primary-strong)" />
        <path d="M8 18L12 10L16 15L20 8" stroke="var(--primary-contrast)" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" />
        <circle cx="20" cy="8" r="2" fill="var(--primary-contrast)" />
      </svg>
      <span>AgentInvest</span>
    </header>

    <main class="login-layout">
      <section class="login-intro" aria-labelledby="intro-title">
        <p class="intro-label">AI 投研工作台</p>
        <h2 id="intro-title">让每次研究，<br />都有据可循。</h2>
        <p class="intro-description">从市场变化到个股研究，将行情、资料与多角色分析放在一起，形成可回看的研究记录。</p>
        <dl class="research-path">
          <div><dt>观察市场</dt><dd>行情走势 · 自选跟踪 · 市场动态</dd></div>
          <div><dt>展开研究</dt><dd>多角色分析 · 工具证据 · 风险关注</dd></div>
          <div><dt>回看判断</dt><dd>分析记录 · 历史复盘 · 预警提醒</dd></div>
        </dl>
      </section>

      <section class="login-box" aria-labelledby="login-title">
        <div class="login-heading">
          <h1 id="login-title">登录工作台</h1>
          <p>继续你的市场观察与个股研究。</p>
        </div>
        <el-form :model="loginForm" :rules="rules" ref="loginFormRef" class="login-form" label-position="top" hide-required-asterisk>
          <el-form-item prop="username" label="用户名">
            <el-input v-model="loginForm.username" placeholder="请输入用户名" autocomplete="username" :prefix-icon="UserIcon" />
          </el-form-item>
          <el-form-item prop="password" label="密码">
            <el-input v-model="loginForm.password" type="password" placeholder="请输入密码" autocomplete="current-password" :prefix-icon="LockIcon" show-password @keyup.enter="handleLogin" />
          </el-form-item>
          <el-form-item class="login-submit">
            <el-button type="primary" @click="handleLogin" :loading="loading">登录</el-button>
          </el-form-item>
        </el-form>
        <p class="login-note">仅供个人学习与研究，不构成投资建议。</p>
      </section>
    </main>
    <footer class="login-footer"><span>AgentInvest</span><span>行情 · 研究 · 复盘</span></footer>
  </div>
</template>

<script setup>
import { ref, reactive } from 'vue'
import { useRouter } from 'vue-router'
import { makePrefixIcon } from '@/utils/iconHelpers'
import { authApi } from '@/api/auth'
import { clearSWRCache } from '@/utils/passiveSWR'

const UserIcon = makePrefixIcon('mdi:account-outline')
const LockIcon = makePrefixIcon('mdi:lock-outline')

const router = useRouter()
const loading = ref(false)
const loginFormRef = ref()

const loginForm = reactive({
  username: '',
  password: ''
})

if (import.meta.env.DEV && import.meta.env.LOCAL_LOGIN) {
  Object.assign(loginForm, import.meta.env.LOCAL_LOGIN)
}

const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

const handleLogin = async () => {
  const valid = await loginFormRef.value.validate().catch(() => false)
  if (!valid) return
  loading.value = true

  try {
    const res = await authApi.login(loginForm)
    if (res.data) {
      clearSWRCache()
      localStorage.setItem('token', res.data.token)
      localStorage.setItem('userId', res.data.userId)
      localStorage.setItem('username', res.data.username)
      ElMessage.success('登录成功')
      router.push('/')
    }
  } catch (error) {
    ElMessage.error(error.message || '登录失败')
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-container {
  min-height: 100vh;
  min-height: 100dvh;
  display: flex;
  flex-direction: column;
  padding: 36px clamp(24px, 5vw, 80px) 24px;
  background: var(--bg-secondary);
}
.login-brand { display: flex; align-items: center; gap: 10px; color: var(--text-primary); font-size: 18px; font-weight: 650; letter-spacing: -0.5px; }
.login-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 360px;
  align-items: center;
  gap: clamp(56px, 8vw, 120px);
  width: min(100%, 1000px);
  flex: 1;
  align-self: center;
  padding: 64px 0 80px;
}
.login-intro { padding-right: 24px; }
.intro-label { margin: 0 0 18px; color: var(--primary-text); font-size: 13px; font-weight: 500; }
.login-intro h2 { margin: 0; color: var(--text-primary); font-size: 32px; font-weight: 600; line-height: 1.55; letter-spacing: -0.8px; }
.intro-description { max-width: 360px; margin: 20px 0 36px; color: var(--text-secondary); font-size: 14px; line-height: 1.9; }
.research-path { border-top: 1px solid var(--border-primary); }
.research-path > div { display: grid; grid-template-columns: 72px 1fr; align-items: baseline; gap: 20px; padding: 18px 0; border-bottom: 1px solid var(--border-secondary); }
.research-path dt { color: var(--text-primary); font-size: 13px; font-weight: 500; }
.research-path dd { margin: 0; color: var(--text-secondary); font-size: 13px; line-height: 1.6; }
.login-box { width: 100%; padding: 32px 0; }
.login-heading h1 { margin: 0 0 8px; font-size: 22px; font-weight: 600; letter-spacing: -0.4px; }
.login-heading p { color: var(--text-secondary); font-size: 14px; line-height: 1.6; }
.login-form { margin-top: 32px; }
:deep(.el-form-item) { margin-bottom: 24px; }
:deep(.el-form-item__label) { margin-bottom: 8px; color: var(--text-primary); font-size: 13px; font-weight: 500; }
:deep(.el-input) { --el-input-height: 46px; }
:deep(.el-input__wrapper) { padding: 0 14px; background: var(--bg-secondary); border-radius: var(--radius-sm); }
:deep(.el-input__prefix) { margin-right: 4px; color: var(--text-tertiary); }
:deep(.el-input__inner) { font-size: 14px; }
:deep(.el-input__inner::placeholder) { color: var(--text-tertiary); font-weight: 400; }
.login-submit { margin-top: 32px; }
.login-submit :deep(.el-button) { width: 100%; height: 46px; font-size: 14px; font-weight: 500; }
.login-note { margin-top: 22px; color: var(--text-tertiary); font-size: 12px; line-height: 1.7; text-align: center; }
.login-footer { display: flex; justify-content: space-between; color: var(--text-tertiary); font-size: 12px; }
@media (max-width: 900px) {
  .login-layout { grid-template-columns: minmax(0, 1fr) 320px; gap: 40px; }
  .login-intro { padding-right: 0; }
  .research-path > div { grid-template-columns: 1fr; gap: 4px; padding: 14px 0; }
}
@media (max-width: 680px) {
  .login-container { padding: 28px 28px 20px; }
  .login-layout { display: flex; width: min(100%, 360px); padding: 48px 0; }
  .login-intro { display: none; }
  .login-box { padding: 0; }
  .login-heading h1 { font-size: 24px; }
  :deep(.el-input__inner) { font-size: 16px; }
  .login-footer { gap: 16px; }
}
</style>
