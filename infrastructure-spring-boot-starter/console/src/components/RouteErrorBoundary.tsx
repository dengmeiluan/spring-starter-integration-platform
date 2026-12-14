import React from 'react';
import { Alert, Button, Space } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';

export interface RouteErrorBoundaryProps {
  routeLabel?: string;
  children: React.ReactNode;
}

interface RouteErrorBoundaryState {
  hasError: boolean;
  errorMessage: string;
}

/**
 * 路由级错误边界（Task 12）：单个 KeepAlive 页面发生未捕获渲染异常时就地降级，
 * 提供「重试渲染」与「返回连接中心」恢复入口，绝不拖垮整个控制台壳层与其他页面。
 */
export class RouteErrorBoundary extends React.Component<
  RouteErrorBoundaryProps,
  RouteErrorBoundaryState
> {
  constructor(props: RouteErrorBoundaryProps) {
    super(props);
    this.state = { hasError: false, errorMessage: '' };
  }

  static getDerivedStateFromError(error: unknown): RouteErrorBoundaryState {
    const message = error instanceof Error && error.message
      ? error.message
      : '页面渲染过程中发生意外异常';
    return { hasError: true, errorMessage: message };
  }

  componentDidCatch(error: unknown): void {
    if (typeof console !== 'undefined' && typeof console.error === 'function') {
      console.error('[InfraConsole] RouteErrorBoundary caught error:', error);
    }
  }

  private readonly handleRetry = (): void => {
    this.setState({ hasError: false, errorMessage: '' });
  };

  private readonly handleGoHome = (): void => {
    this.setState({ hasError: false, errorMessage: '' });
    if (typeof window !== 'undefined') {
      window.history.pushState(null, '', `${window.location.pathname}#/connections`);
      window.dispatchEvent(new HashChangeEvent('hashchange'));
    }
  };

  render(): React.ReactNode {
    if (!this.state.hasError) {
      return this.props.children;
    }
    const label = this.props.routeLabel ? `「${this.props.routeLabel}」` : '当前页面';
    return (
      <div className="page-panel" role="alert" style={{ padding: 24 }}>
        <Alert
          type="error"
          showIcon
          message={`${label}渲染异常，已隔离故障（其他模块仍可正常切换）`}
          description={this.state.errorMessage}
          action={(
            <Space size={8}>
              <Button size="small" type="primary" icon={<ReloadOutlined />} onClick={this.handleRetry}>
                重新加载页面
              </Button>
              <Button size="small" onClick={this.handleGoHome}>
                返回连接中心
              </Button>
            </Space>
          )}
        />
      </div>
    );
  }
}

export default RouteErrorBoundary;
