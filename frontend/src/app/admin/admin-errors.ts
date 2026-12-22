import { HttpErrorResponse } from '@angular/common/http';

/** Traduz os códigos de erro do backend para mensagens das telas de administração. */
export function adminErrorMessage(err: unknown): string {
  if (!(err instanceof HttpErrorResponse)) return 'Erro inesperado.';
  const code: string | undefined = err.error?.error;
  switch (code) {
    case 'NAME_TAKEN':
      return 'Já existe um servidor com esse nome.';
    case 'USERNAME_TAKEN':
      return 'Usuário já existe.';
    case 'INVALID_URL':
      return 'URL inválida: use http:// ou https://, sem parâmetros nem usuário/senha.';
    case 'CANNOT_CHANGE_SELF':
      return 'Você não pode desativar, excluir nem rebaixar a si mesmo.';
    case 'GROUP_NAME_TAKEN':
      return 'Já existe um grupo com esse nome.';
    case 'INVALID_ACTION':
      return 'Ação inválida.';
    case 'UNKNOWN_SERVER':
      return 'Um dos servidores não existe mais. Recarregue a página.';
    case 'UNKNOWN_USER':
      return 'Um dos usuários não existe mais. Recarregue a página.';
    case 'PROFILE_NAME_TAKEN':
      return 'Já existe um perfil com esse nome.';
    case 'SYSTEM_PROFILE':
      return 'O perfil Administrador não pode ser alterado dessa forma.';
    case 'LAST_ADMIN':
      return 'É preciso manter pelo menos um administrador ativo.';
    case 'INITIAL_ADMIN':
      return 'O administrador inicial não pode perder o perfil Administrador, ser desativado nem excluído.';
    case 'INACTIVE_PROFILE':
      return 'Perfil desativado não pode receber novos usuários.';
    case 'UNKNOWN_PROFILE':
      return 'Um dos perfis não existe mais. Recarregue a página.';
    case 'UNKNOWN_GROUP':
      return 'Um dos grupos não existe mais. Recarregue a página.';
    case 'INVALID_SERVER_FILES':
      return 'Containers ocultos inválidos: o servidor precisa estar no grupo e ser Docker, e os nomes dos containers precisam ser válidos.';
    case 'SERVER_HAS_CONTAINER_RESTRICTIONS':
      return 'Este servidor tem containers ocultos em grupos. Mostre todos os containers nesses grupos antes de mudar o tipo.';
    case 'VALIDATION':
      return 'Verifique os campos obrigatórios.';
  }
  if (err.status === 404) return 'Registro não encontrado. Recarregue a página.';
  if (err.status === 403) return 'Sem permissão para esta ação.';
  return `Erro ao salvar (HTTP ${err.status}).`;
}
