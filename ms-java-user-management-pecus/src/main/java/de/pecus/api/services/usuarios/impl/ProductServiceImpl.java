package de.pecus.api.services.usuarios.impl;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.Set;
import de.pecus.api.util.PageRequests;
import de.pecus.api.util.SearchText;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import de.pecus.api.constant.DataConstants;
import de.pecus.api.entities.BrandDO;
import de.pecus.api.entities.CategoryDO;
import de.pecus.api.entities.ProductDO;
import de.pecus.api.entities.SubCategoryDO;
import de.pecus.api.error.FuncionesBusinessError;
import de.pecus.api.repositories.usuarios.BrandRepository;
import de.pecus.api.repositories.usuarios.CategoryRepository;
import de.pecus.api.repositories.usuarios.ProductRepository;
import de.pecus.api.repositories.usuarios.SubCategoryRepository;
import de.pecus.api.services.usuarios.ProductService;
import de.pecus.api.util.ResponseUtil;
import de.pecus.api.auth.CurrentUser;
import de.pecus.api.util.ServiceUtil;
import de.pecus.api.util.StringUtil;
import de.pecus.api.util.ValidatorUtil;
import de.pecus.api.vo.RequestVO;
import de.pecus.api.vo.ResponseVO;
import de.pecus.api.vo.product.CreateProductRequestVO;
import de.pecus.api.vo.product.FindDetailProductRequestVO;
import de.pecus.api.vo.product.FindDetailProductResponseVO;
import de.pecus.api.vo.product.FindListProductRequestVO;
import de.pecus.api.vo.product.FindListProductResponseVO;

/**
 * Clase de logica de negocio para administracion de productes
 * 
 * @author Proa
 *
 */
@Service
@Transactional
public class ProductServiceImpl implements ProductService {

	private static final Set<String> SORTABLE = Set.of("id", "name", "descripcion");

	/** Id of the DEFAULT brand/category/subcategory rows seeded by DataInitializer. */
	private static final Long DEFAULT_REFERENCE_ID = 1L;

	@Autowired
	private ProductRepository productRepository;

	@Autowired
	private BrandRepository brandRepository;

	@Autowired
	private CategoryRepository categoryRepository;

	@Autowired
	private SubCategoryRepository subCategoryRepository;


	/**
	 * Crea un nuevo registro de product
	 * 
	 * @param request Objeto con parametros de entrada de product
	 * 
	 * @return Id generado
	 */
	public ResponseVO<Long> create(RequestVO<de.pecus.api.vo.product.CreateProductRequestVO> request) {

		// Declarar variables
		ResponseVO<Long> response = new ResponseVO<>();
		
			// Validar los parametros de entrada
			if (validateParametersCreate(request, response)) {
		
				// Preparar los datos para actualizar la BB.DD.
				ProductDO productDO = new ProductDO();
				

				productDO.setName(request.getParameters().getName());
				productDO.setDescripcion(request.getParameters().getDescripcion());

				// Link brand, category and subcategory (the DEFAULT rows with id 1 when omitted)
				CreateProductRequestVO parameters = request.getParameters();
				productDO.setBrand(brandRepository.getReferenceById(orDefault(parameters.getIdBrand())));
				productDO.setCategory(categoryRepository.getReferenceById(orDefault(parameters.getIdCategory())));
				productDO.setSubCategory(subCategoryRepository.getReferenceById(orDefault(parameters.getIdSubCategory())));

				// Actualizar los parametros de auditoria
				ServiceUtil.setAuditFields(productDO, request.getToken());
				if (CurrentUser.id() != null) {
					productDO.setCreatorUsername(CurrentUser.id()); // the owner
				}

				// Insertar el registro
				productDO = productRepository.saveAndFlush(productDO);

				// Regresar la respuesta correcta y el objeto a regresar
				response.setSuccess(true);
				response.setData(productDO.getId());
				
			}
		return response;
	}


	/**
	 * Consulta un product por Identificador unico
	 * 
	 * @return Objeto VO con los datos encontrados
	 * @param Id      Identificador del registro a buscar
	 * 
	 * @param request Objeto con los datos de busqueda
	 */
	public ResponseVO<FindDetailProductResponseVO> findDetail(RequestVO<FindDetailProductRequestVO> request) {

		// declaracion de varables
		ResponseVO<FindDetailProductResponseVO> response = new ResponseVO<>();
		FindDetailProductResponseVO salida = new FindDetailProductResponseVO();
		
		// validar que se cumplen las condiciones para realizar la consulta
		if (validateParametersFindDetail(request, response)) {

			ProductDO productDO = this.exists(request.getParameters().getId(), request.getParameters().getName());

			if (ValidatorUtil.isNull(productDO)) {
				ResponseUtil.addError(request, response, FuncionesBusinessError.NOT_FOUND_ERROR, request);
			} else {
				salida.setId(productDO.getId());
				salida.setName(productDO.getName());
				salida.setDescripcion(productDO.getDescripcion());
				salida.setIdBrand(read(productDO.getBrand(), BrandDO::getId));
				salida.setNameBrand(read(productDO.getBrand(), BrandDO::getName));
				salida.setIdCategory(read(productDO.getCategory(), CategoryDO::getId));
				salida.setNameCategory(read(productDO.getCategory(), CategoryDO::getName));
				salida.setIdSubCategory(read(productDO.getSubCategory(), SubCategoryDO::getId));
				salida.setNameSubCategory(read(productDO.getSubCategory(), SubCategoryDO::getName));

				response.setData(salida);
				// regresar la respuesta correcta con los registros obtenidos.
				response.setSuccess(true);
			}
				
		}
			
		return response;
	}



	
	/**
	 * Consulta la base de datos en base a varios parametros
	 * 
	 * @return ReponseVO con los datos encontrados
	 * 
	 * @param request Objeto con parametros de entrada de banner
	 */
	public ResponseVO<List<FindListProductResponseVO>> findList(RequestVO<FindListProductRequestVO> request) {

		// declaracion de varables
		ResponseVO<List<FindListProductResponseVO>> response = new ResponseVO<>();
		
		Page<ProductDO> listaProduct = null;
		
		if (request.getParameters() != null) {

			Pageable pageable = PageRequests.of(request.getPage(), request.getSize(), request.getOrderBy(),
					request.getOrderType(), SORTABLE);

			// ejecucion de la busqueda por el parametro recibido
			listaProduct = productRepository.findList(SearchText.fold(request.getParameters().getName()), CurrentUser.id(), pageable);

			// An empty result is a valid answer: success with an empty list.
			// Regresar la respuesta correcta con los registros obtenidos.
			response.setSuccess(true);
			response.setTotalRows(listaProduct.getTotalElements());
			response.setData(transformListDO(listaProduct.getContent()));
		}
		return response;
	}
	

	
	/*******************************************************************************************************
	 * 
	 * FIN METODOS PUBLICOS
	 * 
	 *******************************************************************************************************/

	/*******************************************************************************************************
	 * 
	 * METODOS VALIDACION
	 * 
	 *******************************************************************************************************/

	/**
	 * Valida que los parametros para la operacion de insercion sean correctos
	 * 
	 * @param request  Objeto con los parametros de entrada
	 * @param response Respuesta donde se agregan los errores
	 * @return true si todos los parametros son correctos
	 */
	private boolean validateParametersCreate(RequestVO<CreateProductRequestVO> request, ResponseVO<Long> response) {
		
		// Obtener los parametros de entrada
		CreateProductRequestVO parameters = request.getParameters();

		// Validaciones de campos obligatorios
		if (StringUtil.isNullOrEmpty(SearchText.canonicalName(parameters.getName()))) {
			ResponseUtil.addError(request, response, 
					FuncionesBusinessError.REQUIRED_ID_NOMBRE_ERROR, request);
		} else {
			parameters.setName(SearchText.canonicalName(parameters.getName()));

				ProductDO registroB = this.exists(null,parameters.getName());
				
				if (!ValidatorUtil.isNull(registroB)) {
					ResponseUtil.addError(request, response, 
							FuncionesBusinessError.DUPLICATED_ERROR, request);					
			}
		}
		
		// Validaciones de campos obligatorios
		if (StringUtil.isNullOrEmpty(parameters.getDescripcion())) {
			ResponseUtil.addError(request, response, FuncionesBusinessError.REQUIRED_DESCRIPCION_ERROR,request);
		} else {
			// Validacion de tamano
			parameters.setDescripcion(StringUtil.substring(parameters.getDescripcion().replace("\u0000", ""), DataConstants.MAX_SIZE_DESCRIPCION));
		}
		
				
		// Regresar el resultado de la validacion
		return ValidatorUtil.isSuccessfulResponse(response);
	}



	/**
	 * Valida que los parametros para la operacion de consulta por nombre sean
	 * correctos
	 * 
	 * @param Id Identificador del registro a buscar
	 * @return true si el nombre no esta vacio
	 * 
	 * @param request  Objeto con los parametros a valida
	 * @param response Respuesta donde se agregan los errores
	 */
	private boolean validateParametersFindDetail(RequestVO<FindDetailProductRequestVO> request, ResponseVO<FindDetailProductResponseVO> response) {

		// Recuperar los parametros de entrada
		FindDetailProductRequestVO parameters = request.getParameters();

		// validar que el campo obligatorio
		if (ValidatorUtil.isNullOrZero(parameters.getId())) {
			
			//Buscar por criterio: Name
			if (ValidatorUtil.isNullOrEmpty(parameters.getName())) {
				ResponseUtil.addError(request, response, FuncionesBusinessError.REQUIRED_ID_ERROR);
			} 
		}
		
		return ValidatorUtil.isSuccessfulResponse(response);
	}




	/**
	 * Obtiene una lista de objetos productVO a partir de una lista de DO
	 * 
	 * @return Lista VO para retorno de resultados
	 * 
	 * @param listaProduct a transformar
	 */
	private List<FindListProductResponseVO> transformListDO(List<ProductDO> listaProduct) {

		// Declarar variables
		List<FindListProductResponseVO> listaProductVO = new ArrayList<>();

		// recorrer el objeto origen
		for (ProductDO productDO : listaProduct) {
			// Se hace la declaracion de variables necesarias
			FindListProductResponseVO productVO = new FindListProductResponseVO();
			
			productVO.setId(productDO.getId());
			productVO.setName(productDO.getName());
			productVO.setPrivateProduct(productDO.getPrivateProduct());
			productVO.setDescripcion(productDO.getDescripcion());
			productVO.setIdBrand(read(productDO.getBrand(), BrandDO::getId));
			productVO.setNameBrand(read(productDO.getBrand(), BrandDO::getName));
			productVO.setIdCategory(read(productDO.getCategory(), CategoryDO::getId));
			productVO.setNameCategory(read(productDO.getCategory(), CategoryDO::getName));
			productVO.setIdSubCategory(read(productDO.getSubCategory(), SubCategoryDO::getId));
			productVO.setNameSubCategory(read(productDO.getSubCategory(), SubCategoryDO::getName));

			listaProductVO.add(productVO);
		}

		return listaProductVO;
	}
	


	/*************************************************************************
	 * Metodo que busca un registro por su id, name
	 * Regresa el objeto de la base de datos o una excepcion con el error
	 * 
	 *************************************************************************/
	public ProductDO exists(Long id, String name){

		ProductDO registro = null;
		try {
			//Validacion de datos de entrada
			if (ValidatorUtil.isNullOrZero(id)) {
				if (ValidatorUtil.isNullOrEmpty(name)) {
					registro = null;
				} else {
					//Buscamos por nombre
					// Names are stored upper-case: match regardless of case and surrounding spaces.
					registro = productRepository.findByName(SearchText.canonicalName(name), CurrentUser.id());
				}
			} else {
				//Consulta
				registro = productRepository.findVisible(id, CurrentUser.id());
			}
			//Validacion de existencia
			if (ValidatorUtil.isNull(registro)) {
				//Genera error
				registro = null;
			}
		} catch (Exception e) {
			registro = null;
		}
		
		return registro;
	}	



	/** The value of a reference the table leaves optional; a product without it must not break the whole list. */
	private static <T, R> R read(T reference, Function<T, R> getter) {
		return reference == null ? null : getter.apply(reference);
	}

	private static Long orDefault(Long id) {
		return ValidatorUtil.isNullOrZero(id) ? DEFAULT_REFERENCE_ID : id;
	}

	
	
}
