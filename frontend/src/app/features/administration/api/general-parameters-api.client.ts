import { HttpClient, HttpParams } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import {
  GeneralParameter,
  GeneralParameterChange,
  GeneralParameterCreate,
  GeneralParameterPage,
  GeneralParameterUpdate,
  GeneralParameterRestore,
} from '../models/general-parameters';

const API = '/internal/api/v1/administration/general-parameters';

@Injectable({ providedIn: 'root' })
export class GeneralParametersApiClient {
  private readonly http = inject(HttpClient);

  search(search = '', page = 0, size = 20): Observable<GeneralParameterPage<GeneralParameter>> {
    return this.http.get<GeneralParameterPage<GeneralParameter>>(API, {
      params: new HttpParams().set('search', search).set('page', page).set('size', size),
    });
  }

  create(body: GeneralParameterCreate): Observable<GeneralParameter> {
    return this.http.post<GeneralParameter>(API, body);
  }

  update(code: string, body: GeneralParameterUpdate): Observable<GeneralParameter> {
    return this.http.put<GeneralParameter>(`${API}/${encodeURIComponent(code)}`, body);
  }

  get(code: string): Observable<GeneralParameter> {
    return this.http.get<GeneralParameter>(`${API}/${encodeURIComponent(code)}`);
  }

  restore(code: string, body: GeneralParameterRestore): Observable<GeneralParameter> {
    return this.http.post<GeneralParameter>(`${API}/${encodeURIComponent(code)}/restore`, body);
  }

  history(
    code: string | null,
    page = 0,
    size = 20,
    filters?: {
      readonly code?: string;
      readonly actor?: string;
      readonly operation?: string;
      readonly from?: string;
      readonly to?: string;
    },
  ): Observable<GeneralParameterPage<GeneralParameterChange>> {
    let params = new HttpParams().set('page', page).set('size', size);
    if (code === null && filters) {
      if (filters.code) params = params.set('code', filters.code);
      if (filters.actor) params = params.set('actor', filters.actor);
      if (filters.operation) params = params.set('operation', filters.operation);
      if (filters.from) params = params.set('from', new Date(filters.from).toISOString());
      if (filters.to) params = params.set('to', new Date(filters.to).toISOString());
    }
    const url = code === null ? `${API}/history` : `${API}/${encodeURIComponent(code)}/history`;
    return this.http.get<GeneralParameterPage<GeneralParameterChange>>(url, { params });
  }
}
