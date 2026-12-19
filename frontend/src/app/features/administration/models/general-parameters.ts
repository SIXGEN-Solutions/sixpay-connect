export interface GeneralParameter {
  readonly typeCode: string;
  readonly valeurCode: string;
  readonly description: string | null;
}

export interface GeneralParameterChange {
  readonly id: string;
  readonly typeCode: string;
  readonly operation: 'CREATE' | 'UPDATE' | 'RESTORE';
  readonly oldValue: string | null;
  readonly newValue: string;
  readonly oldDescription: string | null;
  readonly newDescription: string | null;
  readonly actor: string;
  readonly reason: string;
  readonly changedAt: string;
  readonly restoredFromHistoryId: string | null;
}

export interface GeneralParameterPage<T> {
  readonly content: readonly T[];
  readonly totalElements: number;
  readonly totalPages: number;
  readonly number: number;
  readonly size: number;
}

export interface GeneralParameterCreate {
  readonly typeCode: string;
  readonly valeurCode: string;
  readonly description: string | null;
  readonly reason: string;
}

export interface GeneralParameterRestore {
  readonly targetHistoryId: string;
  readonly expectedCurrentValue: string;
  readonly expectedCurrentDescription: string | null;
  readonly reason: string;
}

export interface GeneralParameterUpdate {
  readonly valeurCode: string;
  readonly description: string | null;
  readonly reason: string;
}
