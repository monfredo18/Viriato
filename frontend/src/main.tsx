import React from 'react'
import ReactDOM from 'react-dom/client'
import { BrowserRouter, Route, Routes } from 'react-router-dom'
import App from './App'
import { AuthProvider } from './auth'
import Portal, { PortalEntrar } from './pages/Portal'
import './styles.css'

/** O portal do cliente não usa o login do escritório: fica fora do AuthProvider. */
const noPortal = window.location.pathname.startsWith('/portal')

ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <BrowserRouter>
      {noPortal ? (
        <Routes>
          <Route path="/portal/entrar" element={<PortalEntrar />} />
          <Route path="/portal" element={<Portal />} />
          <Route path="*" element={<Portal />} />
        </Routes>
      ) : (
        <AuthProvider>
          <App />
        </AuthProvider>
      )}
    </BrowserRouter>
  </React.StrictMode>,
)
