@@ main 0x10e0
10e0	f30f1efa	endbr64	
10e4	55	push	rbp
10e5	53	push	rbx
10e6	4883ec08	sub	rsp, 8
10ea	83ff01	cmp	edi, 1
10ed	0f8e82000000	jle	0x1175
10f3	89fd	mov	ebp, edi
10f5	488b7e08	mov	rdi, qword ptr [rsi + 8]
10f9	4889f3	mov	rbx, rsi
10fc	e87f020000	call	0x1380
1101	be03000000	mov	esi, 3
1106	bf02000000	mov	edi, 2
110b	e870010000	call	0x1280
1110	bf05000000	mov	edi, 5
1115	89c6	mov	esi, eax
1117	e8d4010000	call	0x12f0
111c	bf0a000000	mov	edi, 0xa
1121	89c1	mov	ecx, eax
1123	e888010000	call	0x12b0
1128	4189f0	mov	r8d, esi
112b	bf01000000	mov	edi, 1
1130	488d35090f0000	lea	rsi, [rip + 0xf09]
1137	89c2	mov	edx, eax
1139	31c0	xor	eax, eax
113b	e890ffffff	call	0x10d0
1140	89ef	mov	edi, ebp
1142	e859020000	call	0x13a0
1147	bf1b000000	mov	edi, 0x1b
114c	89c2	mov	edx, eax
114e	e8bd010000	call	0x1310
1153	89ef	mov	edi, ebp
1155	89c6	mov	esi, eax
1157	e834010000	call	0x1290
115c	488b7b08	mov	rdi, qword ptr [rbx + 8]
1160	be61000000	mov	esi, 0x61
1165	89c2	mov	edx, eax
1167	e864020000	call	0x13d0
116c	01d0	add	eax, edx
116e	4883c408	add	rsp, 8
1172	5b	pop	rbx
1173	5d	pop	rbp
1174	c3	ret	
1175	488d3db10e0000	lea	rdi, [rip + 0xeb1]
117c	e81fffffff	call	0x10a0
1181	b801000000	mov	eax, 1
1186	ebe6	jmp	0x116e
@@ _start 0x1190
1190	f30f1efa	endbr64	
1194	31ed	xor	ebp, ebp
1196	4989d1	mov	r9, rdx
1199	5e	pop	rsi
119a	4889e2	mov	rdx, rsp
119d	4883e4f0	and	rsp, 0xfffffffffffffff0
11a1	50	push	rax
11a2	54	push	rsp
11a3	4531c0	xor	r8d, r8d
11a6	31c9	xor	ecx, ecx
11a8	488d3d31ffffff	lea	rdi, [rip - 0xcf]
11af	ff15232e0000	call	qword ptr [rip + 0x2e23]
11b5	f4	hlt	
@@ add 0x1280
1280	f30f1efa	endbr64	
1284	8d0437	lea	eax, [rdi + rsi]
1287	c3	ret	
@@ max3 0x1290
1290	f30f1efa	endbr64	
1294	39d6	cmp	esi, edx
1296	89f8	mov	eax, edi
1298	0f4cf2	cmovl	esi, edx
129b	39fe	cmp	esi, edi
129d	0f4dc6	cmovge	eax, esi
12a0	c3	ret	
@@ sum_to 0x12b0
12b0	f30f1efa	endbr64	
12b4	85ff	test	edi, edi
12b6	7e28	jle	0x12e0
12b8	83c701	add	edi, 1
12bb	b801000000	mov	eax, 1
12c0	4531c0	xor	r8d, r8d
12c3	0f1f440000	nop	dword ptr [rax + rax]
12c8	4101c0	add	r8d, eax
12cb	83c001	add	eax, 1
12ce	39f8	cmp	eax, edi
12d0	75f6	jne	0x12c8
12d2	4489c0	mov	eax, r8d
12d5	c3	ret	
12d6	662e0f1f840000000000	nop	word ptr [rax + rax]
12e0	4531c0	xor	r8d, r8d
12e3	4489c0	mov	eax, r8d
12e6	c3	ret	
@@ fact 0x12f0
12f0	f30f1efa	endbr64	
12f4	b801000000	mov	eax, 1
12f9	83ff01	cmp	edi, 1
12fc	7e0f	jle	0x130d
12fe	6690	nop	
1300	89fa	mov	edx, edi
1302	83ef01	sub	edi, 1
1305	0fafc2	imul	eax, edx
1308	83ff01	cmp	edi, 1
130b	75f3	jne	0x1300
130d	c3	ret	
@@ collatz 0x1310
1310	f30f1efa	endbr64	
1314	31c0	xor	eax, eax
1316	83ff01	cmp	edi, 1
1319	7511	jne	0x132c
131b	eb23	jmp	0x1340
131d	0f1f00	nop	dword ptr [rax]
1320	8d7c7f01	lea	edi, [rdi + rdi*2 + 1]
1324	83c001	add	eax, 1
1327	83ff01	cmp	edi, 1
132a	7410	je	0x133c
132c	40f6c701	test	dil, 1
1330	75ee	jne	0x1320
1332	d1ef	shr	edi, 1
1334	83c001	add	eax, 1
1337	83ff01	cmp	edi, 1
133a	75f0	jne	0x132c
133c	c3	ret	
133d	0f1f00	nop	dword ptr [rax]
1340	c3	ret	
@@ my_strlen 0x1350
1350	f30f1efa	endbr64	
1354	31c0	xor	eax, eax
1356	803f00	cmp	byte ptr [rdi], 0
1359	7415	je	0x1370
135b	0f1f440000	nop	dword ptr [rax + rax]
1360	4883c001	add	rax, 1
1364	803c0700	cmp	byte ptr [rdi + rax], 0
1368	75f6	jne	0x1360
136a	c3	ret	
136b	0f1f440000	nop	dword ptr [rax + rax]
1370	c3	ret	
@@ greet 0x1380
1380	f30f1efa	endbr64	
1384	4889fa	mov	rdx, rdi
1387	488d35760c0000	lea	rsi, [rip + 0xc76]
138e	bf01000000	mov	edi, 1
1393	31c0	xor	eax, eax
1395	e936fdffff	jmp	0x10d0
@@ classify 0x13a0
13a0	f30f1efa	endbr64	
13a4	85ff	test	edi, edi
13a6	7813	js	0x13bb
13a8	b800000000	mov	eax, 0
13ad	7411	je	0x13c0
13af	31c0	xor	eax, eax
13b1	83ff64	cmp	edi, 0x64
13b4	0f9fc0	setg	al
13b7	83c001	add	eax, 1
13ba	c3	ret	
13bb	b8ffffffff	mov	eax, 0xffffffff
13c0	c3	ret	
@@ count_char 0x13d0
13d0	f30f1efa	endbr64	
13d4	0fb607	movzx	eax, byte ptr [rdi]
13d7	4531c0	xor	r8d, r8d
13da	84c0	test	al, al
13dc	7419	je	0x13f7
13de	6690	nop	
13e0	4038c6	cmp	sil, al
13e3	0f94c0	sete	al
13e6	4883c701	add	rdi, 1
13ea	0fb6c0	movzx	eax, al
13ed	4101c0	add	r8d, eax
13f0	0fb607	movzx	eax, byte ptr [rdi]
13f3	84c0	test	al, al
13f5	75e9	jne	0x13e0
13f7	4489c0	mov	eax, r8d
13fa	c3	ret	
@@ fill 0x1400
1400	f30f1efa	endbr64	
1404	85f6	test	esi, esi
1406	7e19	jle	0x1421
1408	4863f6	movsxd	rsi, esi
140b	31c0	xor	eax, eax
140d	0f1f00	nop	dword ptr [rax]
1410	89c2	mov	edx, eax
1412	0fafd0	imul	edx, eax
1415	891487	mov	dword ptr [rdi + rax*4], edx
1418	4883c001	add	rax, 1
141c	4839f0	cmp	rax, rsi
141f	75ef	jne	0x1410
1421	c3	ret	
@@ use_buf 0x1430
1430	f30f1efa	endbr64	
1434	4883ec38	sub	rsp, 0x38
1438	4889fe	mov	rsi, rdi
143b	ba1f000000	mov	edx, 0x1f
1440	64488b042528000000	mov	rax, qword ptr fs:[0x28]
1449	4889442428	mov	qword ptr [rsp + 0x28], rax
144e	31c0	xor	eax, eax
1450	4889e7	mov	rdi, rsp
1453	e838fcffff	call	0x1090
1458	c644241f00	mov	byte ptr [rsp + 0x1f], 0
145d	4889c7	mov	rdi, rax
1460	e84bfcffff	call	0x10b0
1465	488b542428	mov	rdx, qword ptr [rsp + 0x28]
146a	64482b142528000000	sub	rdx, qword ptr fs:[0x28]
1473	7505	jne	0x147a
1475	4883c438	add	rsp, 0x38
1479	c3	ret	
147a	e841fcffff	call	0x10c0
@@ divmod 0x1480
1480	f30f1efa	endbr64	
1484	89f8	mov	eax, edi
1486	85f6	test	esi, esi
1488	7406	je	0x1490
148a	99	cdq	
148b	f7fe	idiv	esi
148d	01d0	add	eax, edx
148f	c3	ret	
1490	b8ffffffff	mov	eax, 0xffffffff
1495	c3	ret	
@@ dayval 0x14a0
14a0	f30f1efa	endbr64	
14a4	83ef01	sub	edi, 1
14a7	b8ffffffff	mov	eax, 0xffffffff
14ac	83ff05	cmp	edi, 5
14af	770a	ja	0x14bb
14b1	488d05c80b0000	lea	rax, [rip + 0xbc8]
14b8	8b04b8	mov	eax, dword ptr [rax + rdi*4]
14bb	c3	ret	
@@ name_of 0x14c0
14c0	f30f1efa	endbr64	
14c4	83ff04	cmp	edi, 4
14c7	775f	ja	0x1528
14c9	488d15800b0000	lea	rdx, [rip + 0xb80]
14d0	89ff	mov	edi, edi
14d2	486304ba	movsxd	rax, dword ptr [rdx + rdi*4]
14d6	4801d0	add	rax, rdx
14d9	3effe0	notrack jmp	rax
14dc	0f1f4000	nop	dword ptr [rax]
14e0	488d052e0b0000	lea	rax, [rip + 0xb2e]
14e7	c3	ret	
14e8	0f1f840000000000	nop	dword ptr [rax + rax]
14f0	488d05190b0000	lea	rax, [rip + 0xb19]
14f7	c3	ret	
14f8	0f1f840000000000	nop	dword ptr [rax + rax]
1500	488d051c0b0000	lea	rax, [rip + 0xb1c]
1507	c3	ret	
1508	0f1f840000000000	nop	dword ptr [rax + rax]
1510	488d05020b0000	lea	rax, [rip + 0xb02]
1517	c3	ret	
1518	0f1f840000000000	nop	dword ptr [rax + rax]
1520	488d05f60a0000	lea	rax, [rip + 0xaf6]
1527	c3	ret	
1528	488d05f90a0000	lea	rax, [rip + 0xaf9]
152f	c3	ret	
@@ vm_run 0x1530
1530	f30f1efa	endbr64	
1534	85f6	test	esi, esi
1536	0f8e84000000	jle	0x15c0
153c	8d46ff	lea	eax, [rsi - 1]
153f	4531c0	xor	r8d, r8d
1542	488d151b0b0000	lea	rdx, [rip + 0xb1b]
1549	488d4c0701	lea	rcx, [rdi + rax + 1]
154e	6690	nop	
1550	803f05	cmp	byte ptr [rdi], 5
1553	7760	ja	0x15b5
1555	0fb607	movzx	eax, byte ptr [rdi]
1558	48630482	movsxd	rax, dword ptr [rdx + rax*4]
155c	4801d0	add	rax, rdx
155f	3effe0	notrack jmp	rax
1562	660f1f440000	nop	word ptr [rax + rax]
1568	4501c0	add	r8d, r8d
156b	4883c701	add	rdi, 1
156f	4839cf	cmp	rdi, rcx
1572	75dc	jne	0x1550
1574	4489c0	mov	eax, r8d
1577	c3	ret	
1578	0f1f840000000000	nop	dword ptr [rax + rax]
1580	4183f055	xor	r8d, 0x55
1584	ebe5	jmp	0x156b
1586	662e0f1f840000000000	nop	word ptr [rax + rax]
1590	4183e801	sub	r8d, 1
1594	ebd5	jmp	0x156b
1596	662e0f1f840000000000	nop	word ptr [rax + rax]
15a0	4183c001	add	r8d, 1
15a4	ebc5	jmp	0x156b
15a6	662e0f1f840000000000	nop	word ptr [rax + rax]
15b0	41f7d8	neg	r8d
15b3	ebb6	jmp	0x156b
15b5	41f7d8	neg	r8d
15b8	4489c0	mov	eax, r8d
15bb	c3	ret	
15bc	0f1f4000	nop	dword ptr [rax]
15c0	4531c0	xor	r8d, r8d
15c3	ebaf	jmp	0x1574
