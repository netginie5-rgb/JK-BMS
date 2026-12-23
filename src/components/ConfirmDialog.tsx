interface ConfirmDialogProps {
  open: boolean;
  title: string;
  description: string;
  confirmLabel?: string;
  destructive?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}

export function ConfirmDialog({
  open,
  title,
  description,
  confirmLabel = 'Confirm',
  destructive = false,
  onConfirm,
  onCancel,
}: ConfirmDialogProps) {
  if (!open) return null;

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4"
      role="dialog"
      aria-modal="true"
      aria-labelledby="confirm-dialog-title"
    >
      <div className="w-full max-w-sm rounded-xl border border-[#24344d] bg-[#0f172a] p-6">
        <h3 id="confirm-dialog-title" className="text-base font-semibold text-[#f8fafc]">
          {title}
        </h3>
        <p className="mt-2 text-sm leading-relaxed text-[#94a3b8]">{description}</p>
        <div className="mt-6 flex items-center justify-end gap-3">
          <button
            type="button"
            onClick={onCancel}
            className="min-h-[42px] rounded-lg border border-[#24344d] bg-[#162033] px-4 py-2 text-sm font-medium text-[#cbd5e1] transition-colors hover:border-[#334155] hover:text-white cursor-pointer"
          >
            Cancel
          </button>
          <button
            type="button"
            onClick={onConfirm}
            className={`min-h-[42px] rounded-lg px-4 py-2 text-sm font-semibold transition-colors cursor-pointer ${
              destructive
                ? 'bg-[#f43f5e] text-white hover:bg-[#dc2626]'
                : 'bg-[#f59e0b] text-[#090d16] hover:bg-[#fbbf24]'
            }`}
          >
            {confirmLabel}
          </button>
        </div>
      </div>
    </div>
  );
}
