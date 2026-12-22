import { useGame } from './store'

export function estateAction(action: string, target: string, quantity: number | string = 1) {
  return useGame().act('/estate/action', { action, target, quantity: String(quantity) })
}
