"""
Migration só de ESTADO: mapeia a tabela ``propriedade`` (fazendas), que já existe no banco do grupo desde
o ``001_schema_inicial.sql``. Como o modelo é ``managed = False``, nada muda no banco.
"""

import django.db.models.manager
from django.db import migrations, models


class Migration(migrations.Migration):

    dependencies = [
        ('contas', '0002_senha_somente_escrita'),
    ]

    operations = [
        migrations.CreateModel(
            name='Propriedade',
            fields=[
                ('data_criacao', models.DateTimeField(auto_now_add=True)),
                ('data_atualizacao', models.DateTimeField(auto_now=True)),
                ('deletado_em', models.DateTimeField(blank=True, null=True)),
                ('sync_seq', models.BigIntegerField(default=0, editable=False)),
                ('id_propriedade', models.AutoField(primary_key=True, serialize=False)),
                ('nome_fazenda', models.CharField(max_length=150)),
                ('localizacao', models.CharField(max_length=200)),
                ('latitude', models.DecimalField(blank=True, decimal_places=6, max_digits=9, null=True)),
                ('longitude', models.DecimalField(blank=True, decimal_places=6, max_digits=9, null=True)),
            ],
            options={
                'db_table': 'propriedade',
                'ordering': ['nome_fazenda', 'id_propriedade'],
                'managed': False,
                'base_manager_name': 'todos',
            },
            managers=[
                ('objects', django.db.models.manager.Manager()),
                ('todos', django.db.models.manager.Manager()),
            ],
        ),
    ]
