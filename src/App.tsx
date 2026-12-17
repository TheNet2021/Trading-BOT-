import React from 'react';
import {
  Bell,
  Bot,
  CandlestickChart,
  Compass,
  LayoutDashboard,
  PieChart,
  Settings,
  Sliders,
  Sparkles,
  Wrench,
  X,
} from 'lucide-react';
import { TradingProvider, useTrading } from './store/TradingContext';
import { getStrings } from './domain/appStrings';
import { AppRoute } from './types/trading';
import { LiveStreamPill, StatusPill } from './components/FintechPrimitives';
import { AuthScreen } from './screens/AuthScreen';
import { HomeDashboardScreen } from './screens/HomeDashboardScreen';
import { MarketsExplorerScreen } from './screens/MarketsExplorerScreen';
import { CoinDetailScreen } from './screens/CoinDetailScreen';
import { TradeTerminalScreen } from './screens/TradeTerminalScreen';
import { AiCenterScreen } from './screens/AiCenterScreen';
import { PortfolioAssetScreen } from './screens/PortfolioAssetScreen';
import { StrategiesScreen } from './screens/StrategiesScreen';
import { ToolsHubScreen } from './screens/ToolsScreens';
import {
  AiDecisionLogsScreen,
  NotificationsScreen,
  TradingHistoryScreen,
} from './screens/LogsAndNotificationsScreens';
import {
  AiAgentConfigScreen,
  AppSettingsScreen,
  BinanceConnectionScreen,
  CapitalManagementScreen,
  ControlHubScreen,
  RiskManagementScreen,
} from './screens/SettingsAndHubScreens';

const AppShell: React.FC = () => {
  const {
    isUnlocked,
    route,
    navigate,
    mode,
    wsConnected,
    tickerSource,
    unreadNotificationsCount,
    banner,
    dismissBanner,
    settings,
  } = useTrading();

  if (!isUnlocked) {
    return <AuthScreen />;
  }

  const s = getStrings(settings.language);

  const navItems: Array<{ id: AppRoute; label: string; icon: React.ReactNode }> = [
    { id: 'home', label: s.navHome, icon: <LayoutDashboard className="h-4 w-4" /> },
    { id: 'markets', label: s.navMarkets, icon: <Compass className="h-4 w-4" /> },
    { id: 'trade', label: s.navTrade, icon: <CandlestickChart className="h-4 w-4" /> },
    { id: 'ai', label: s.navAi, icon: <Bot className="h-4 w-4" /> },
    { id: 'portfolio', label: s.navPortfolio, icon: <PieChart className="h-4 w-4" /> },
    { id: 'strategies', label: s.navStrategies, icon: <Sparkles className="h-4 w-4" /> },
    { id: 'tools', label: s.navTools, icon: <Wrench className="h-4 w-4" /> },
    { id: 'hub', label: s.navHub, icon: <Sliders className="h-4 w-4" /> },
  ];

  const renderScreen = () => {
    switch (route) {
      case 'home':
        return <HomeDashboardScreen />;
      case 'markets':
        return <MarketsExplorerScreen />;
      case 'coin_detail':
        return <CoinDetailScreen />;
      case 'trade':
        return <TradeTerminalScreen />;
      case 'ai':
        return <AiCenterScreen />;
      case 'portfolio':
        return <PortfolioAssetScreen />;
      case 'strategies':
        return <StrategiesScreen />;
      case 'tools':
        return <ToolsHubScreen />;
      case 'notifications':
        return <NotificationsScreen />;
      case 'hub':
        return <ControlHubScreen />;
      case 'binance_connection':
        return <BinanceConnectionScreen />;
      case 'ai_agent_config':
        return <AiAgentConfigScreen />;
      case 'capital_management':
        return <CapitalManagementScreen />;
      case 'risk_management':
        return <RiskManagementScreen />;
      case 'app_settings':
        return <AppSettingsScreen />;
      case 'trading_history':
        return <TradingHistoryScreen />;
      case 'ai_decision_logs':
        return <AiDecisionLogsScreen />;
      default:
        return <HomeDashboardScreen />;
    }
  };

  const mobileNav = navItems.slice(0, 5);

  return (
    <div className="flex min-h-screen bg-[#05070E] text-[#F8FAFC]">
      {/* Desktop Sidebar Rail */}
      <aside className="hidden w-60 shrink-0 flex-col border-r border-[#232F4B] bg-[#0A0E19] md:flex">
        <div className="flex items-center gap-3 border-b border-[#232F4B] px-4 py-4">
          <img
            src="/assets/img_launcher_logo.jpg"
            alt="NEMOTRADE AI"
            className="h-9 w-9 rounded-lg border border-[#3B4E78] object-cover"
          />
          <div>
            <div className="font-display text-sm font-bold tracking-tight text-[#F8FAFC]">{s.appName}</div>
            <div className="text-[10px] font-semibold text-[var(--accent-light)] uppercase">{mode} TERMINAL</div>
          </div>
        </div>

        <nav className="flex-1 space-y-1 p-3">
          {navItems.map((item) => {
            const active =
              route === item.id ||
              (item.id === 'markets' && route === 'coin_detail') ||
              (item.id === 'hub' &&
                [
                  'binance_connection',
                  'ai_agent_config',
                  'capital_management',
                  'risk_management',
                  'app_settings',
                  'trading_history',
                  'ai_decision_logs',
                ].includes(route));
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => navigate(item.id)}
                className={`flex w-full items-center gap-3 rounded-xl px-3 py-2.5 text-xs font-semibold transition-colors ${
                  active
                    ? 'bg-[var(--accent)] text-white shadow-sm'
                    : 'text-[#94A3B8] hover:bg-[#101626] hover:text-[#F8FAFC]'
                }`}
              >
                {item.icon}
                <span>{item.label}</span>
              </button>
            );
          })}
        </nav>

        <div className="border-t border-[#232F4B] p-3">
          <button
            type="button"
            onClick={() => navigate('app_settings')}
            className="flex w-full items-center gap-2 rounded-xl border border-[#232F4B] bg-[#05070E] px-3 py-2 text-xs font-semibold text-[#94A3B8] hover:text-white"
          >
            <Settings className="h-3.5 w-3.5" />
            <span>{s.appSettings}</span>
          </button>
        </div>
      </aside>

      {/* Main Content Column */}
      <div className="flex min-w-0 flex-1 flex-col">
        {/* Crisp Single-Row Top Bar */}
        <header className="sticky top-0 z-30 flex h-14 items-center justify-between border-b border-[#232F4B] bg-[#0A0E19]/90 px-4 backdrop-blur-md">
          <div className="flex items-center gap-3">
            <img
              src="/assets/img_launcher_logo.jpg"
              alt="NEMOTRADE"
              className="h-7 w-7 rounded-md object-cover md:hidden"
            />
            <LiveStreamPill connected={wsConnected} source={tickerSource} />
            <StatusPill
              label={mode}
              tone={mode === 'LIVE' ? 'loss' : mode === 'TESTNET' ? 'warning' : 'accent'}
            />
          </div>

          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => navigate('notifications')}
              aria-label={s.notifications}
              className="relative rounded-lg border border-[#232F4B] bg-[#101626] p-2 text-[#94A3B8] hover:border-[var(--accent)] hover:text-white"
            >
              <Bell className="h-4 w-4" />
              {unreadNotificationsCount > 0 && (
                <span className="absolute -right-1 -top-1 flex h-4 min-w-[16px] items-center justify-center rounded-full bg-[#FF4D67] px-1 font-mono-num text-[10px] font-bold text-white">
                  {unreadNotificationsCount}
                </span>
              )}
            </button>
            <button
              type="button"
              onClick={() => navigate('hub')}
              aria-label={s.navHub}
              className="rounded-lg border border-[#232F4B] bg-[#101626] p-2 text-[#94A3B8] hover:border-[var(--accent)] hover:text-white"
            >
              <Sliders className="h-4 w-4" />
            </button>
          </div>
        </header>

        {/* Action Toast Banner */}
        {banner && (
          <div className="px-4 pt-3">
            <div
              className={`flex items-center justify-between rounded-xl border px-3.5 py-2.5 text-xs font-medium ${
                banner.type === 'error'
                  ? 'border-[#FF4D67]/50 bg-[#FF4D67]/12 text-[#FF4D67]'
                  : banner.type === 'success'
                  ? 'border-[#00D084]/50 bg-[#00D084]/12 text-[#00D084]'
                  : 'border-[var(--accent)]/50 bg-[var(--accent-muted)] text-[#F8FAFC]'
              }`}
            >
              <span>{banner.text}</span>
              <button type="button" onClick={dismissBanner}>
                <X className="h-3.5 w-3.5" />
              </button>
            </div>
          </div>
        )}

        {/* Scrollable Screen Container */}
        <main className="mx-auto w-full max-w-[1440px] flex-1 p-4 pb-24 md:p-6 md:pb-8">
          {renderScreen()}
        </main>
      </div>

      {/* Mobile Bottom Nav */}
      <nav className="fixed inset-x-0 bottom-0 z-30 flex items-center justify-around border-t border-[#232F4B] bg-[#0A0E19]/95 py-2 backdrop-blur-md md:hidden">
        {mobileNav.map((item) => {
          const active = route === item.id;
          return (
            <button
              key={item.id}
              type="button"
              onClick={() => navigate(item.id)}
              className={`flex flex-col items-center gap-0.5 px-2 py-1 text-[10px] font-semibold ${
                active ? 'text-[var(--accent-light)]' : 'text-[#94A3B8]'
              }`}
            >
              {item.icon}
              <span>{item.label}</span>
            </button>
          );
        })}
      </nav>
    </div>
  );
};

export function App() {
  return (
    <TradingProvider>
      <AppShell />
    </TradingProvider>
  );
}

export default App;
