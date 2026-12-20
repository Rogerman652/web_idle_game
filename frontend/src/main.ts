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
      .filter((p) => p.type)
      .map((p) => ({ path: '/' + p.id, name: p.id, component: Activity, props: { type: p.type } })),
    { path: '/inventory', name: 'inventory', component: Inventory },
    { path: '/forge', name: 'forge', component: Forge },
    { path: '/reports', name: 'reports', component: Reports },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})
createApp(App).use(createPinia()).use(router).mount('#app')
