-- Vinculo do pedido de venda com a conta do cliente (customer_profiles).
-- Nullable de proposito: vendas internas do dashboard e pedidos de convidado
-- (checkout publico) nao tem cliente dono; so o pedido criado pelo cliente
-- autenticado na loja nasce carimbado. Sem backfill: pedido antigo nao ganha
-- dono por snapshot de e-mail, que nao e prova de posse.
ALTER TABLE sales_orders
    ADD COLUMN customer_id BIGINT;

ALTER TABLE sales_orders
    ADD CONSTRAINT fk_sales_orders_customer
        FOREIGN KEY (customer_id) REFERENCES customer_profiles (id);

CREATE INDEX idx_sales_orders_customer ON sales_orders (customer_id);
