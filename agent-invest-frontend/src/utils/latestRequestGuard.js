export const createLatestRequestGuard = () => {
  let version = 0

  return {
    issue: () => {
      version += 1
      return version
    },
    invalidate: () => {
      version += 1
    },
    isCurrent: requestVersion => requestVersion === version
  }
}
