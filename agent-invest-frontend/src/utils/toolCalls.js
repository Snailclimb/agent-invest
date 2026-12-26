export const getToolCallEntryName = tool => {
  if (typeof tool === 'string') return tool
  return tool?.name || ''
}

export const upsertToolCall = (message, toolData) => {
  if (!message.toolCalls) message.toolCalls = []

  let next
  if (typeof toolData === 'string') {
    try {
      next = JSON.parse(toolData)
    } catch {
      next = { name: toolData, status: 'done' }
    }
  } else if (toolData && typeof toolData === 'object') {
    next = { ...toolData }
  } else {
    return
  }

  const name = getToolCallEntryName(next)
  const status = next.status || 'done'
  const terminal = status === 'done' || status === 'failed'

  if (!name) {
    message.toolCalls.push(next)
    return
  }

  for (let i = message.toolCalls.length - 1; i >= 0; i--) {
    const current = message.toolCalls[i]
    const currentId = typeof current === 'object' && current ? current.id : undefined
    if (next.id && currentId === next.id) {
      message.toolCalls[i] = { ...current, ...next, status }
      return
    }
  }

  if ((terminal || status === 'calling') && !next.id) {
    for (let i = message.toolCalls.length - 1; i >= 0; i--) {
      const current = message.toolCalls[i]
      const currentName = getToolCallEntryName(current)
      const currentStatus = typeof current === 'object' && current ? current.status : undefined
      if (currentName === name && currentStatus === 'calling') {
        message.toolCalls[i] = { ...current, ...next, status }
        return
      }
    }
  }

  message.toolCalls.push(next)
}

export const mergeToolCallsFromHistory = list => {
  if (!Array.isArray(list) || list.length === 0) return []
  const message = { toolCalls: [] }
  for (const tool of list) upsertToolCall(message, tool)
  return message.toolCalls
}
