import { Button } from 'antd';
import type { ButtonProps } from 'antd';
import { useAuthStore } from '../store/auth';

interface PermissionButtonProps extends ButtonProps {
  permission: string;
}

export default function PermissionButton({ permission, ...props }: PermissionButtonProps) {
  // 2.0.53 第七轮：selector 必须返回原始值（permissions.includes）——此前返回恒稳定的
  // hasPermission 函数引用，zustand Object.is 判等后权限集到达/回收都不触发重渲染，
  // 按钮停留在过期可见性上（首屏权限晚到时按钮一直隐藏）
  const permitted = useAuthStore((state) => state.permissions.includes(permission));
  if (!permitted) {
    return null;
  }
  return <Button {...props} />;
}

