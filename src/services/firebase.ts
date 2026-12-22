import { initializeApp } from 'firebase/app';
import {
  collection,
  doc,
  getDoc,
  getDocFromServer,
  getDocs,
  getFirestore,
  query,
  setDoc,
  updateDoc,
  where,
} from 'firebase/firestore';
import firebaseConfig from '../../firebase-applet-config.json';
import type { DriverSettings } from '../types/ride';

const app = initializeApp(firebaseConfig);
export const db = getFirestore(app, firebaseConfig.firestoreDatabaseId);

export enum OperationType {
  CREATE = 'create',
  UPDATE = 'update',
  DELETE = 'delete',
  LIST = 'list',
  GET = 'get',
  WRITE = 'write',
}

export interface FirestoreErrorInfo {
  error: string;
  operationType: OperationType;
  path: string | null;
}

export function handleFirestoreError(
  error: unknown,
  operationType: OperationType,
  path: string | null
): never {
  const errInfo: FirestoreErrorInfo = {
    error: error instanceof Error ? error.message : String(error),
    operationType,
    path,
  };
  console.error('Firestore Error:', JSON.stringify(errInfo));
  throw new Error(JSON.stringify(errInfo));
}

export async function testConnection(): Promise<boolean> {
  try {
    await getDocFromServer(doc(db, 'test', 'connection'));
    return true;
  } catch (error) {
    if (error instanceof Error && error.message.includes('the client is offline')) {
      console.warn('Firebase em modo offline.');
    }
    return false;
  }
}

// Executa teste silencioso na inicialização
testConnection().catch(() => {});

export interface UserAccount {
  id: string;
  name: string;
  phone: string;
  email: string;
  passwordHash: string;
  settings?: DriverSettings;
  createdAt: string;
  updatedAt: string;
}

function normalizeStr(s: string): string {
  return s.trim().toLowerCase();
}

function normalizePhone(p: string): string {
  return p.replace(/\D/g, '');
}

export function hashSimple(str: string): string {
  // Simple deterministic hash for password check in client-only demo
  let hash = 0;
  for (let i = 0; i < str.length; i++) {
    hash = (hash << 5) - hash + str.charCodeAt(i);
    hash |= 0;
  }
  return 'h_' + Math.abs(hash).toString(16);
}

const STORAGE_ACTIVE_USER_KEY = 'clickcerto_active_user_v1';

export function getActiveLocalUser(): UserAccount | null {
  try {
    const raw = localStorage.getItem(STORAGE_ACTIVE_USER_KEY);
    return raw ? JSON.parse(raw) : null;
  } catch {
    return null;
  }
}

export function saveActiveLocalUser(user: UserAccount | null) {
  try {
    if (user) {
      localStorage.setItem(STORAGE_ACTIVE_USER_KEY, JSON.stringify(user));
    } else {
      localStorage.removeItem(STORAGE_ACTIVE_USER_KEY);
    }
  } catch {
    // ignore
  }
}

/**
 * Cria um novo cadastro na nuvem
 */
export async function registerUserInCloud(
  name: string,
  phone: string,
  email: string,
  password: string,
  currentSettings?: DriverSettings
): Promise<UserAccount> {
  const normEmail = normalizeStr(email);
  const normPhone = normalizePhone(phone);
  const userId = 'usr_' + normEmail.replace(/[^a-z0-9]/g, '_');

  const path = 'users';
  try {
    const existingRef = doc(db, path, userId);
    const snap = await getDoc(existingRef);
    if (snap.exists()) {
      throw new Error('Já existe uma conta cadastrada com este e-mail. Use o Resgate ou faça Login.');
    }

    const user: UserAccount = {
      id: userId,
      name: name.trim(),
      phone: normPhone,
      email: normEmail,
      passwordHash: hashSimple(password),
      settings: currentSettings,
      createdAt: new Date().toISOString(),
      updatedAt: new Date().toISOString(),
    };

    await setDoc(existingRef, user);
    saveActiveLocalUser(user);
    return user;
  } catch (error) {
    if (error instanceof Error && error.message.includes('Já existe')) {
      throw error;
    }
    handleFirestoreError(error, OperationType.WRITE, `${path}/${userId}`);
  }
}

/**
 * Login com Email e Senha
 */
export async function loginUserInCloud(
  emailOrPhone: string,
  password: string
): Promise<UserAccount> {
  const clean = normalizeStr(emailOrPhone);
  const cleanPhone = normalizePhone(emailOrPhone);
  const path = 'users';

  try {
    const col = collection(db, path);
    // Tenta por email
    let q = query(col, where('email', '==', clean));
    let snap = await getDocs(q);

    // Se não achou e tem dígitos, tenta por telefone
    if (snap.empty && cleanPhone.length >= 8) {
      q = query(col, where('phone', '==', cleanPhone));
      snap = await getDocs(q);
    }

    if (snap.empty) {
      throw new Error('Nenhum cadastro encontrado com este e-mail ou telefone.');
    }

    const user = snap.docs[0].data() as UserAccount;
    if (user.passwordHash !== hashSimple(password)) {
      throw new Error('Senha incorreta. Caso tenha esquecido, use o Resgate de Conta.');
    }

    saveActiveLocalUser(user);
    return user;
  } catch (error) {
    if (error instanceof Error && (error.message.includes('Nenhum') || error.message.includes('Senha'))) {
      throw error;
    }
    handleFirestoreError(error, OperationType.LIST, path);
  }
}

/**
 * Resgate de conta / Recuperação de Senha por E-mail, Telefone e Nome
 */
export async function recoverAccountInCloud(
  email: string,
  phone: string,
  name: string
): Promise<UserAccount> {
  const normEmail = normalizeStr(email);
  const normPhone = normalizePhone(phone);
  const normName = normalizeStr(name);
  const path = 'users';

  try {
    const col = collection(db, path);
    const q = query(col, where('email', '==', normEmail));
    const snap = await getDocs(q);

    if (snap.empty) {
      throw new Error('E-mail não localizado na nuvem. Verifique o endereço digitado.');
    }

    const candidate = snap.docs[0].data() as UserAccount;

    // Valida se o Telefone bate
    const candidatePhone = normalizePhone(candidate.phone);
    if (candidatePhone !== normPhone) {
      throw new Error('O telefone informado não confere com o cadastrado neste e-mail.');
    }

    // Valida se o Nome bate (contém o primeiro nome ou similar)
    const candidateName = normalizeStr(candidate.name);
    const firstName = normName.split(' ')[0];
    if (!candidateName.includes(firstName) && !normName.includes(candidateName.split(' ')[0])) {
      throw new Error('O nome informado não confere com o titular cadastrado.');
    }

    // Todos os 3 dados conferem! Salva como usuário ativo local
    saveActiveLocalUser(candidate);
    return candidate;
  } catch (error) {
    if (error instanceof Error && (error.message.includes('não') || error.message.includes('confere'))) {
      throw error;
    }
    handleFirestoreError(error, OperationType.LIST, path);
  }
}

/**
 * Atualizar a Senha da Conta (após validação de resgate)
 */
export async function updateAccountPassword(
  userId: string,
  newPassword: string
): Promise<void> {
  const path = `users/${userId}`;
  try {
    const ref = doc(db, 'users', userId);
    await updateDoc(ref, {
      passwordHash: hashSimple(newPassword),
      updatedAt: new Date().toISOString(),
    });

    const current = getActiveLocalUser();
    if (current && current.id === userId) {
      current.passwordHash = hashSimple(newPassword);
      saveActiveLocalUser(current);
    }
  } catch (error) {
    handleFirestoreError(error, OperationType.UPDATE, path);
  }
}

/**
 * Sincroniza as configurações locais do motorista com a Nuvem
 */
export async function syncSettingsToCloud(
  userId: string,
  settings: DriverSettings
): Promise<void> {
  const path = `users/${userId}`;
  try {
    const ref = doc(db, 'users', userId);
    await updateDoc(ref, {
      settings,
      updatedAt: new Date().toISOString(),
    });

    const current = getActiveLocalUser();
    if (current && current.id === userId) {
      current.settings = settings;
      saveActiveLocalUser(current);
    }
  } catch (error) {
    handleFirestoreError(error, OperationType.UPDATE, path);
  }
}
