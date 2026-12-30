import { CommonModule } from '@angular/common';
import { HttpClient, HttpHeaders, HttpParams } from '@angular/common/http';
import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';

interface Transaction {
  transactionId: string;
  bookedAt: string;
  amount: number;
  currency: string;
  description: string;
  idempotencyKey: string;
}

interface DocumentRow {
  documentId: string;
  filename: string;
  mediaType: string;
  status: 'PROCESSING' | 'NEEDS_REVIEW' | 'ACCEPTED' | 'REJECTED';
  createdAt: string;
}

interface TaxSummary {
  currency: string;
  transactionCount: number;
  income: number;
  expenses: number;
  net: number;
  invoiceCount: number;
  invoiceTax: number;
}

interface AuditEntry {
  auditId: string;
  actorUserId: string | null;
  occurredAt: string;
  action: string;
  entityType: string;
  entityId: string;
  beforeState: unknown;
  afterState: unknown;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null;
}

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './app.component.html',
})
export class AppComponent {
  private readonly http = inject(HttpClient);

  email = '';
  password = '';
  tenantId = '';
  authenticated = false;
  loading = false;
  error = '';
  notice = '';
  from = `${new Date().getFullYear()}-01-01`;
  to = new Date().toISOString().slice(0, 10);
  transactions: Transaction[] = [];
  documents: DocumentRow[] = [];
  summaries: TaxSummary[] = [];
  auditEntries: AuditEntry[] = [];
  importJson = JSON.stringify({
    accountId: 'mock-current-account',
    currency: 'EUR',
    transactions: [
      {
        idempotencyKey: 'statement-2026-001',
        bookedAt: new Date().toISOString().slice(0, 10),
        amount: -42.5,
        currency: 'EUR',
        description: 'Office supplies',
      },
    ],
  }, null, 2);

  constructor() {
    this.to = new Date().toISOString().slice(0, 10);
  }

  connect(): void {
    this.error = '';
    this.notice = '';
    if (!this.email.trim() || !this.password || !this.isUuid(this.tenantId)) {
      this.error = 'Plotëso email-in, fjalëkalimin dhe një Tenant ID UUID të vlefshëm.';
      return;
    }
    this.authenticated = true;
    this.refresh();
  }

  disconnect(): void {
    this.authenticated = false;
    this.password = '';
    this.transactions = [];
    this.documents = [];
    this.summaries = [];
    this.auditEntries = [];
    this.error = '';
    this.notice = '';
  }

  refresh(): void {
    if (!this.authenticated) {
      return;
    }
    this.loading = true;
    this.error = '';
    const params = new HttpParams().set('from', this.from).set('to', this.to);
    this.http.get<Transaction[]>('/api/banking/transactions', { headers: this.headers(), params })
      .subscribe({
        next: (rows) => { this.transactions = rows; },
        error: (error: unknown) => { this.showError(error); },
      });
    this.http.get<TaxSummary[]>('/api/reports/tax', { headers: this.headers(), params })
      .subscribe({
        next: (rows) => { this.summaries = rows; },
        error: (error: unknown) => { this.showError(error); },
      });
    this.http.get<DocumentRow[]>('/api/documents', { headers: this.headers() })
      .subscribe({
        next: (rows) => { this.documents = rows; },
        error: (error: unknown) => { this.showError(error); },
      });
    this.http.get<AuditEntry[]>('/api/audit', { headers: this.headers() })
      .subscribe({
        next: (rows) => {
          this.auditEntries = rows;
          this.loading = false;
        },
        error: (error: unknown) => {
          this.showError(error);
          this.loading = false;
        },
      });
  }

  enqueueImport(): void {
    this.error = '';
    this.notice = '';
    let payload: unknown;
    try {
      payload = JSON.parse(this.importJson) as unknown;
    } catch {
      this.error = 'JSON i importit nuk është i vlefshëm.';
      return;
    }
    this.http.post<{ eventId: string }>('/api/banking/imports', payload, { headers: this.headers() })
      .subscribe({
        next: ({ eventId }) => {
          this.notice = `Importi u vendos në radhë · ${eventId}`;
          window.setTimeout(() => this.refresh(), 1500);
        },
        error: (error: unknown) => { this.showError(error); },
      });
  }

  uploadDocument(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.item(0);
    if (!file) {
      return;
    }
    const form = new FormData();
    form.append('file', file);
    this.error = '';
    this.notice = '';
    this.http.post<{ status: string }>('/api/documents', form, { headers: this.headers() })
      .subscribe({
        next: ({ status }) => {
          this.notice = `Dokumenti u përpunua · ${this.statusLabel(status)}`;
          this.refresh();
        },
        error: (error: unknown) => { this.showError(error); },
      });
    input.value = '';
  }

  downloadCsv(): void {
    const params = new HttpParams().set('from', this.from).set('to', this.to);
    this.http.get('/api/reports/tax.csv', {
      headers: this.headers(),
      params,
      responseType: 'blob',
    }).subscribe({
      next: (file) => {
        const url = URL.createObjectURL(file);
        const anchor = document.createElement('a');
        anchor.href = url;
        anchor.download = 'tax-summary.csv';
        anchor.click();
        URL.revokeObjectURL(url);
      },
      error: (error: unknown) => { this.showError(error); },
    });
  }

  statusLabel(status: string): string {
    const labels: Record<string, string> = {
      PROCESSING: 'Në përpunim',
      NEEDS_REVIEW: 'Kërkon kontroll',
      ACCEPTED: 'Pranuar',
      REJECTED: 'Refuzuar',
    };
    return labels[status] ?? status;
  }

  trackById(_index: number, row: { transactionId?: string; documentId?: string; auditId?: string }): string {
    return row.transactionId ?? row.documentId ?? row.auditId ?? String(_index);
  }

  private headers(): HttpHeaders {
    const credentials = new TextEncoder().encode(`${this.email}:${this.password}`);
    const binary = Array.from(credentials, (value) => String.fromCharCode(value)).join('');
    return new HttpHeaders({
      Authorization: `Basic ${btoa(binary)}`,
      'X-Tenant-Id': this.tenantId,
    });
  }

  private showError(error: unknown): void {
    if (!isRecord(error)) {
      this.error = 'Kërkesa dështoi. Kontrollo lidhjen me shërbimin.';
      return;
    }

    const body = error['error'];
    if (typeof body === 'string' && body.length > 0) {
      this.error = body;
      return;
    }
    if (isRecord(body)) {
      const message = body['error'] ?? body['message'];
      if (typeof message === 'string' && message.length > 0) {
        this.error = message;
        return;
      }
    }

    const status = typeof error['status'] === 'number' ? error['status'] : undefined;
    if (status === 0) {
      this.error = 'Backend-i nuk po përgjigjet. Nise me Docker Compose dhe provo përsëri.';
    } else if (status === 401) {
      this.error = 'Email-i ose fjalëkalimi nuk është i saktë.';
    } else if (status === 403) {
      this.error = 'Ky përdorues nuk ka qasje në tenant-in e zgjedhur.';
    } else if (status !== undefined && status >= 500) {
      this.error = `Backend-i ktheu gabim HTTP ${status}. Kontrollo që shërbimet e Docker Compose janë aktive.`;
    } else {
      this.error = 'Kërkesa dështoi. Kontrollo hyrjen dhe provo përsëri.';
    }
  }

  private isUuid(value: string): boolean {
    return /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
  }
}
