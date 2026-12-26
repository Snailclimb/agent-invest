import { h } from 'vue'
import { Icon } from '@iconify/vue'

export const makePrefixIcon = (iconName) => (props) => h(Icon, { icon: iconName, ...props })
