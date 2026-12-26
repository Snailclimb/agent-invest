import { ref, onMounted, onBeforeUnmount } from 'vue'
import { isMobileViewport } from '@/utils/breakpoint'

export function useMobileViewport() {
  const mobile = ref(isMobileViewport(window.innerWidth))
  const update = () => { mobile.value = isMobileViewport(window.innerWidth) }
  onMounted(() => window.addEventListener('resize', update))
  onBeforeUnmount(() => window.removeEventListener('resize', update))
  return mobile
}
