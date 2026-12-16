import { Suspense, lazy } from 'react';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { AuthProvider } from './context/AuthContext.jsx';
import { ToastProvider } from './context/ToastContext.jsx';
import AppLayout from './layouts/AppLayout.jsx';
import { RequireAuth, RequireRole } from './routes/guards.jsx';
import LoginPage from './pages/LoginPage.jsx';
import MyRequestsPage from './pages/MyRequestsPage.jsx';
import RequestFormPage from './pages/RequestFormPage.jsx';
import RequestDetailPage from './pages/RequestDetailPage.jsx';
import ApprovalQueuePage from './pages/ApprovalQueuePage.jsx';
import BudgetHistoryPage from './pages/BudgetHistoryPage.jsx';
// The chart library is large, so the two pages that draw charts load on demand.
const DashboardPage = lazy(() => import('./pages/DashboardPage.jsx'));
const BudgetsPage = lazy(() => import('./pages/BudgetsPage.jsx'));
import NotFoundPage from './pages/NotFoundPage.jsx';

export function AppRoutes() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route element={<RequireAuth><AppLayout /></RequireAuth>}>
        <Route index element={<Navigate to="/dashboard" replace />} />
        <Route path="/dashboard" element={<DashboardPage />} />
        <Route path="/requests" element={<MyRequestsPage />} />
        <Route path="/requests/new" element={<RequestFormPage />} />
        <Route path="/requests/:id" element={<RequestDetailPage />} />
        <Route path="/requests/:id/edit" element={<RequestFormPage />} />
        <Route path="/approvals" element={<RequireRole roles={['MANAGER', 'FINANCE']}><ApprovalQueuePage /></RequireRole>} />
        <Route path="/budgets" element={<BudgetsPage />} />
        <Route path="/budget-history" element={<RequireRole roles={['FINANCE']}><BudgetHistoryPage /></RequireRole>} />
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
  );
}

export default function App() {
  return (
    <BrowserRouter>
      <ToastProvider>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </ToastProvider>
    </BrowserRouter>
  );
}
