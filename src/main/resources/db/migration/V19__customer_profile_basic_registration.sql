-- Cadastro básico de visitante: a compra sem login na loja grava um perfil de
-- cliente básico (PF, não verificado) SEM usuário de autenticação vinculado -
-- ele não consegue logar nem acessa nada - e possivelmente sem telefone.
-- Perfis registrados pelos fluxos normais (auto-cadastro PF e criação PJ pelo
-- admin) continuam exigindo usuário e telefone pelas validações de domínio;
-- aqui muda só a nulidade das colunas.
ALTER TABLE customer_profiles
    ALTER COLUMN auth_user_id DROP NOT NULL;

ALTER TABLE customer_profiles
    ALTER COLUMN phone DROP NOT NULL;
