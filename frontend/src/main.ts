import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import Character from './pages/Character.vue'
import Activity from './pages/Activity.vue'
import Inventory from './pages/Inventory.vue'
import Forge from './pages/Forge.vue'
import Reports from './pages/Reports.vue'
import { pages } from './navigation'
import './styles.css'

const router = createRouter({
  history: createWebHistory(),
  scrollBehavior: (_to, _from, saved) => saved ?? { top: 0 },
  routes: [
    { path: '/', name: 'character', component: Character },
    ...pages
      .filter((p) => p.type && p.type !== 'TRADE')
      .map((p) => ({ path: '/' + p.id, name: p.id, component: Activity, props: { type: p.type } })),
    { path: '/inventory', name: 'inventory', component: Inventory },
    { path: '/equipment', name: 'equipment', component: () => import('./pages/Equipment.vue') },
    { path: '/forge', name: 'forge', component: Forge },
    { path: '/book', name: 'book', component: () => import('./pages/CollectionBook.vue') },
    { path: '/commerce', name: 'commerce', component: () => import('./pages/Commerce.vue') },
    { path: '/market', name: 'market', component: () => import('./pages/Market.vue') },
    { path: '/garden', name: 'garden', component: () => import('./pages/Garden.vue') },
    { path: '/reports', name: 'reports', component: Reports },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})
createApp(App).use(createPinia()).use(router).mount('#app')
